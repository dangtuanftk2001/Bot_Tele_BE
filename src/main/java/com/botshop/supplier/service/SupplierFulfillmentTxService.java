package com.botshop.supplier.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.DeliveryContentBuilder;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.entity.SupplierFulfillmentOutbox;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.supplier.repository.SupplierFulfillmentOutboxRepository;
import com.botshop.voucher.service.VoucherService;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static com.botshop.order.service.DeliveryContentBuilder.escapeHtml;

@Slf4j
@Service
@RequiredArgsConstructor
public class SupplierFulfillmentTxService {

    static final int LEASE_MINUTES = 3;

    /** Lý do hiển thị chung cho khách khi đơn nguồn API / Buff Token tự động hủy & hoàn tiền (không lộ chi tiết nguồn). */
    public static final String CUSTOMER_SUPPLIER_ERROR_REASON = "Hệ thống bị lỗi, hãy liên hệ tele admin";

    public record ClaimedJob(
            Long outboxId,
            Long orderId,
            String orderCode,
            Long supplierId,
            String fulfillmentType,
            String previousStatus,
            String lockToken,
            BigDecimal expectedMaxCostVnd,
            BigDecimal soldTotalVnd,
            String externalOrderRef,
            int attemptCount,
            Long orderItemId,
            Long productId,
            Long externalProductId,
            Integer quantity,
            String buffOrdersText,
            Integer buffTotalBillions,
            Long customerTelegramId,
            String externalProductKey,
            String externalVariantKey,
            BigDecimal actualCostVnd
    ) {
        public ClaimedJob(
                Long outboxId,
                Long orderId,
                String orderCode,
                Long supplierId,
                String fulfillmentType,
                String previousStatus,
                String lockToken,
                BigDecimal expectedMaxCostVnd,
                BigDecimal soldTotalVnd,
                String externalOrderRef,
                int attemptCount,
                Long orderItemId,
                Long productId,
                Long externalProductId,
                Integer quantity,
                String buffOrdersText,
                Integer buffTotalBillions,
                Long customerTelegramId
        ) {
            this(outboxId, orderId, orderCode, supplierId, fulfillmentType, previousStatus, lockToken,
                    expectedMaxCostVnd, soldTotalVnd, externalOrderRef, attemptCount, orderItemId,
                    productId, externalProductId, quantity, buffOrdersText, buffTotalBillions,
                    customerTelegramId, null, null, null);
        }
    }

    public record RefundOutcome(
            boolean refunded,
            Long customerTelegramId,
            String orderCode,
            BigDecimal refundAmount,
            BigDecimal newWalletBalance,
            boolean voucherReleased,
            String voucherCode,
            String customerReason,
            String adminAlertMessage
    ) {}

    private final SupplierFulfillmentOutboxRepository fulfillmentRepository;
    private final SupplierConfigRepository supplierConfigRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final ProductRepository productRepository;
    private final AccountRepository accountRepository;
    private final DeliveryOutboxRepository deliveryOutboxRepository;
    private final WalletService walletService;
    private final VoucherService voucherService;
    private final TelegramCustomerRepository customerRepository;
    private final NotificationService notificationService;
    private final DeliveryContentBuilder deliveryContentBuilder;
    private final SupplierSyncService supplierSyncService;

    @Transactional
    public List<ClaimedJob> claimBatch(String lockToken) {
        LocalDateTime now = LocalDateTime.now();
        List<SupplierFulfillmentOutbox> candidates = fulfillmentRepository.findClaimableForUpdate(now, PageRequest.of(0, 10));
        List<ClaimedJob> jobs = new ArrayList<>();

        for (SupplierFulfillmentOutbox outbox : candidates) {
            String prevStatus = outbox.getStatus();

            // Lease hết hạn khi đang PROCESSING mà chưa có mã đơn nguồn -> không dám mua lại tránh mua đúp!
            if ("PROCESSING".equals(prevStatus) && (outbox.getExternalOrderRef() == null || outbox.getExternalOrderRef().isBlank())) {
                outbox.setStatus("REVIEW_REQUIRED");
                outbox.setLastError("Tiến trình mua hàng bị gián đoạn (hết hạn lease) - cần kiểm tra lịch sử bên nguồn để tránh mua trùng");
                outbox.setLockToken(null);
                outbox.setLockedUntil(null);
                fulfillmentRepository.save(outbox);

                OrderTable order = orderRepository.findByIdForUpdate(outbox.getOrderId()).orElse(null);
                if (order != null && "SUPPLIER_PENDING".equals(order.getStatus())) {
                    order.setStatus("SUPPLIER_REVIEW_REQUIRED");
                    appendAdminNote(order, "[CẦN KIỂM TRA NGUỒN] Lease hết hạn trong lúc gọi API nguồn. Kiểm tra /api/orders bên nguồn trước khi xử lý.");
                    orderRepository.save(order);
                    notificationService.createNotification(
                            "Cần kiểm tra đơn nguồn hàng",
                            "Đơn " + order.getOrderCode() + " bị gián đoạn trong lúc gọi API nguồn. Vui lòng kiểm tra lịch sử bên nguồn!",
                            "SUPPLIER",
                            order.getOrderCode()
                    );
                }
                continue;
            }

            OrderTable order = orderRepository.findById(outbox.getOrderId()).orElse(null);
            if (order == null || !"SUPPLIER_PENDING".equals(order.getStatus())) {
                outbox.setStatus("REVIEW_REQUIRED");
                outbox.setLastError("Đơn hàng không còn ở trạng thái SUPPLIER_PENDING");
                outbox.setLockToken(null);
                outbox.setLockedUntil(null);
                fulfillmentRepository.save(outbox);
                continue;
            }

            Long orderItemId = null;
            Long productId = null;
            Long externalProductId = null;
            String externalProductKey = null;
            String externalVariantKey = null;
            Integer quantity = null;
            if ("BUY_PRODUCT".equals(outbox.getFulfillmentType())) {
                List<OrderItem> items = orderItemRepository.findByOrderIdOrderByIdAsc(order.getId());
                if (!items.isEmpty()) {
                    OrderItem first = items.get(0);
                    orderItemId = first.getId();
                    if (first.getProduct() != null) {
                        productId = first.getProduct().getId();
                        externalProductId = first.getProduct().getExternalProductId();
                        externalProductKey = first.getProduct().resolveExternalProductKey();
                        externalVariantKey = first.getProduct().getExternalVariantKey();
                    }
                    quantity = first.getQuantity();
                }
            }

            outbox.setStatus("PROCESSING");
            outbox.setLockToken(lockToken);
            outbox.setLockedUntil(now.plusMinutes(LEASE_MINUTES));
            fulfillmentRepository.save(outbox);

            Long customerTgId = order.getCustomerTelegramId() != null
                    ? order.getCustomerTelegramId()
                    : (order.getCustomer() != null ? order.getCustomer().getTelegramId() : null);

            jobs.add(new ClaimedJob(
                    outbox.getId(),
                    order.getId(),
                    order.getOrderCode(),
                    outbox.getSupplierId(),
                    outbox.getFulfillmentType(),
                    prevStatus,
                    lockToken,
                    outbox.getExpectedMaxCostVnd(),
                    outbox.getSoldTotalVnd(),
                    outbox.getExternalOrderRef(),
                    outbox.getAttemptCount() != null ? outbox.getAttemptCount() : 0,
                    orderItemId,
                    productId,
                    externalProductId,
                    quantity,
                    order.getBuffOrdersText(),
                    order.getBuffTotalBillions(),
                    customerTgId,
                    externalProductKey,
                    externalVariantKey,
                    outbox.getActualCostVnd()
            ));
        }
        return jobs;
    }

    @Transactional
    public void completeProductFulfillment(ClaimedJob job, SupplierApiDtos.BuyResponse buyResponse, String rawResponse) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return;

        OrderTable order = orderRepository.findByIdForUpdate(job.orderId()).orElse(null);
        if (order == null) return;

        OrderItem item = job.orderItemId() != null ? orderItemRepository.findById(job.orderItemId()).orElse(null) : null;
        Product product = item != null ? item.getProduct() : null;

        List<String> rawItems = buyResponse.getItems() != null ? buyResponse.getItems() : List.of();
        List<Account> savedAccounts = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();

        for (String rawItem : rawItems) {
            if (rawItem == null || rawItem.isBlank()) continue;
            Account acc = Account.builder()
                    .product(product)
                    .accountData(List.of(rawItem.trim()))
                    // Để null để tránh đụng uk_account_product_fingerprint khi nguồn trả lại link khuyến mãi / sản phẩm test
                    .credentialFingerprint(null)
                    .status("SOLD")
                    .orderItem(item)
                    .importSource("EXTERNAL_API")
                    .soldAt(now)
                    .build();
            savedAccounts.add(accountRepository.save(acc));
        }

        String orderGroup = buyResponse.getOrder() != null ? buyResponse.getOrder().getOrderGroup() : null;
        BigDecimal actualCost = buyResponse.getOrder() != null ? buyResponse.getOrder().getTotalPrice() : null;
        int bonus = (buyResponse.getOrder() != null && buyResponse.getOrder().getBonus() != null)
                ? buyResponse.getOrder().getBonus() : 0;

        StringBuilder content = new StringBuilder(deliveryContentBuilder.orderHeader(order));
        if (item != null) {
            content.append(deliveryContentBuilder.buildItemBlock(item, savedAccounts));
        }
        if (bonus > 0) {
            content.append("🎁 <i>Đơn hàng bao gồm ").append(bonus).append(" sản phẩm tặng kèm từ khuyến mãi!</i>\n");
        }

        order.setExternalOrderRef(orderGroup);
        order.setSupplierCostTotal(actualCost);
        if (actualCost != null) {
            order.setCostTotal(actualCost);
            if (item != null) {
                item.setCostTotal(actualCost);
                orderItemRepository.save(item);
            }
        }
        order.setStatus("DELIVERY_PENDING");
        orderRepository.save(order);

        Long customerTgId = resolveCustomerTelegramId(order);
        if (customerTgId != null) {
            DeliveryOutbox deliveryOutbox = deliveryOutboxRepository.findByOrderId(order.getId())
                    .orElseGet(() -> DeliveryOutbox.builder()
                            .orderId(order.getId())
                            .customerTelegramId(customerTgId)
                            .credentialContent(content.toString())
                            .status("PENDING")
                            .build());
            deliveryOutbox.setCredentialContent(content.toString());
            deliveryOutbox.setStatus("PENDING");
            deliveryOutboxRepository.save(deliveryOutbox);
        } else {
            order.setStatus("DELIVERY_REVIEW_REQUIRED");
            orderRepository.save(order);
        }

        outbox.setStatus("SUCCEEDED");
        outbox.setExternalOrderRef(orderGroup);
        outbox.setActualCostVnd(actualCost);
        outbox.setRawResponse(truncate(rawResponse, 8000));
        outbox.setLastError(null);
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);

        if (buyResponse.getNewBalance() != null) {
            supplierSyncService.updateCachedBalance(job.supplierId(), buyResponse.getNewBalance());
        }
    }

    @Transactional
    public void transitionProductDeliveryToPolling(ClaimedJob job, String externalOrderRef, BigDecimal actualCostVnd, String rawResponse) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return;

        OrderTable order = orderRepository.findByIdForUpdate(job.orderId()).orElse(null);
        if (order != null) {
            order.setExternalOrderRef(externalOrderRef);
            if (actualCostVnd != null) {
                order.setSupplierCostTotal(actualCostVnd);
                order.setCostTotal(actualCostVnd);
            }
            orderRepository.save(order);
        }

        outbox.setStatus("POLLING");
        outbox.setExternalOrderRef(externalOrderRef);
        if (actualCostVnd != null) {
            outbox.setActualCostVnd(actualCostVnd);
        }
        outbox.setRawResponse(truncate(rawResponse, 8000));
        outbox.setAttemptCount(0);
        outbox.setNextAttemptAt(LocalDateTime.now().plusSeconds(4));
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);
    }

    @Transactional
    public void rescheduleProductDeliveryPolling(ClaimedJob job, String errorNote) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return;

        int nextCount = (outbox.getAttemptCount() != null ? outbox.getAttemptCount() : 0) + 1;
        if (nextCount >= 30) { // ~2-3 phút
            markReviewRequiredLocked(outbox, job.orderId(),
                    "Đã tạo đơn nguồn (" + outbox.getExternalOrderRef()
                            + ") nhưng chưa nhận được tài khoản bàn giao sau 30 lần kiểm tra. Vui lòng kiểm tra đơn trên nguồn hàng!",
                    null);
            return;
        }
        outbox.setStatus("POLLING");
        outbox.setAttemptCount(nextCount);
        if (errorNote != null) {
            outbox.setLastError(truncate(errorNote, 2000));
        }
        outbox.setNextAttemptAt(LocalDateTime.now().plusSeconds(5));
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);
    }

    @Transactional
    public void transitionBuffToPolling(ClaimedJob job, String batchId, BigDecimal actualCostVnd, String rawResponse) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return;

        OrderTable order = orderRepository.findByIdForUpdate(job.orderId()).orElse(null);
        if (order != null) {
            order.setExternalOrderRef(batchId);
            order.setSupplierCostTotal(actualCostVnd);
            if (actualCostVnd != null) {
                order.setCostTotal(actualCostVnd);
            }
            orderRepository.save(order);
        }

        outbox.setStatus("POLLING");
        outbox.setExternalOrderRef(batchId);
        outbox.setActualCostVnd(actualCostVnd);
        outbox.setRawResponse(truncate(rawResponse, 8000));
        outbox.setAttemptCount(0);
        outbox.setNextAttemptAt(LocalDateTime.now().plusSeconds(5));
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);
    }

    @Transactional
    public void reschedulePolling(ClaimedJob job, String errorNote) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return;

        int nextCount = (outbox.getAttemptCount() != null ? outbox.getAttemptCount() : 0) + 1;
        if (nextCount >= 180) { // ~18 phút
            markReviewRequiredLocked(outbox, job.orderId(),
                    "Buff Token quá thời gian chờ hoàn tất (batch_id=" + outbox.getExternalOrderRef() + "). Vui lòng kiểm tra /api/buff/status.",
                    null);
            return;
        }
        outbox.setStatus("POLLING");
        outbox.setAttemptCount(nextCount);
        if (errorNote != null) {
            outbox.setLastError(truncate(errorNote, 2000));
        }
        outbox.setNextAttemptAt(LocalDateTime.now().plusSeconds(6));
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);
    }

    @Transactional
    public void scheduleRetry(ClaimedJob job, int delaySeconds, String errorNote) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return;

        outbox.setStatus("PENDING");
        outbox.setAttemptCount((outbox.getAttemptCount() != null ? outbox.getAttemptCount() : 0) + 1);
        outbox.setLastError(truncate(errorNote, 2000));
        outbox.setNextAttemptAt(LocalDateTime.now().plusSeconds(delaySeconds));
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);
    }

    @Transactional
    public RefundOutcome completeBuffBatchDone(ClaimedJob job, SupplierApiDtos.BuffStatusResponse statusRes, String rawResponse) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return null;

        OrderTable order = orderRepository.findByIdForUpdate(job.orderId()).orElse(null);
        if (order == null) return null;

        List<SupplierApiDtos.BuffOrderLine> lines = statusRes.getOrders() != null ? statusRes.getOrders() : List.of();
        int doneCount = 0;
        int failedCount = 0;
        int needsCheckCount = 0;
        int totalB = 0;
        int failedB = 0;

        for (SupplierApiDtos.BuffOrderLine line : lines) {
            int qtyB = line.getQuantityB() != null ? line.getQuantityB() : 0;
            totalB += qtyB;
            String st = line.getStatus() != null ? line.getStatus().toLowerCase() : "";
            if ("done".equals(st)) {
                doneCount++;
            } else if ("failed".equals(st)) {
                failedCount++;
                failedB += qtyB;
            } else {
                needsCheckCount++;
            }
        }

        if (needsCheckCount > 0) {
            markReviewRequiredLocked(outbox, order.getId(),
                    "Đơn Buff Token (batch " + statusRes.getBatchId() + ") có " + needsCheckCount
                            + " dòng ở trạng thái needs_check. Vui lòng kiểm tra với nhà cung cấp.",
                    rawResponse);
            return null;
        }

        // Toàn bộ các dòng đều failed -> hoàn tiền 100% vào ví khách
        if (doneCount == 0 && failedCount > 0) {
            return refundOrderLocked(outbox, order,
                    CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Buff Token batch " + statusRes.getBatchId() + " thất bại toàn bộ (" + failedCount + " dòng)",
                    rawResponse, null);
        }

        // Hoàn thành toàn bộ hoặc một phần
        BigDecimal partialRefund = BigDecimal.ZERO;
        Long customerTgId = resolveCustomerTelegramId(order);
        if (failedCount > 0 && failedB > 0 && totalB > 0 && customerTgId != null
                && order.getTotalAmount() != null && order.getTotalAmount().signum() > 0) {
            partialRefund = order.getTotalAmount()
                    .multiply(BigDecimal.valueOf(failedB))
                    .divide(BigDecimal.valueOf(totalB), 0, RoundingMode.CEILING);
            if (partialRefund.compareTo(order.getTotalAmount()) > 0) {
                partialRefund = order.getTotalAmount();
            }
            if (partialRefund.signum() > 0) {
                walletService.refundToWallet(
                        customerTgId,
                        partialRefund,
                        order,
                        "PARTIAL_REFUND_BUFF_" + order.getId(),
                        "Hoàn tiền phần Buff Token thất bại đơn " + order.getOrderCode() + " (" + failedB + "/" + totalB + "B)"
                );
                decreaseCustomerSpent(customerTgId, partialRefund);
                appendAdminNote(order, String.format(
                        "[BUFF LỖI 1 PHẦN] Thành công %d dòng, thất bại %d dòng (%d/%dB). Đã hoàn %,dđ vào ví khách.",
                        doneCount, failedCount, failedB, totalB, partialRefund.longValue()));
                notificationService.createNotification(
                        "Đơn Buff Token lỗi một phần",
                        String.format("Đơn %s (batch %s): %d thành công, %d thất bại. Đã tự động hoàn %,dđ vào ví khách.",
                                order.getOrderCode(), statusRes.getBatchId(), doneCount, failedCount, partialRefund.longValue()),
                        "SUPPLIER",
                        order.getOrderCode()
                );
            }
        }

        // Tạo nội dung kết quả bàn giao đẩy vào DeliveryOutbox
        StringBuilder html = new StringBuilder();
        html.append("⚡ <b>KẾT QUẢ BUFF TOKEN MUSE AI</b>\n\n");
        html.append(deliveryContentBuilder.orderHeader(order));
        for (SupplierApiDtos.BuffOrderLine line : lines) {
            boolean ok = "done".equalsIgnoreCase(line.getStatus());
            html.append(ok ? "✅ " : "❌ ")
                    .append("<code>").append(escapeHtml(line.getInviteCode())).append("</code>")
                    .append(" • <b>").append(line.getQuantityB()).append("B</b> — ")
                    .append(ok ? "Thành công" : "Thất bại").append("\n");
        }
        if (partialRefund.signum() > 0) {
            html.append("\n💰 <b>Hoàn tiền phần lỗi:</b> +")
                    .append(String.format("%,d", partialRefund.longValue()))
                    .append("đ đã được cộng vào <b>Ví Bot</b> của bạn.\n");
        }

        order.setStatus("DELIVERY_PENDING");
        orderRepository.save(order);

        if (customerTgId != null) {
            DeliveryOutbox deliveryOutbox = deliveryOutboxRepository.findByOrderId(order.getId())
                    .orElseGet(() -> DeliveryOutbox.builder()
                            .orderId(order.getId())
                            .customerTelegramId(customerTgId)
                            .credentialContent(html.toString())
                            .status("PENDING")
                            .build());
            deliveryOutbox.setCredentialContent(html.toString());
            deliveryOutbox.setStatus("PENDING");
            deliveryOutboxRepository.save(deliveryOutbox);
        }

        outbox.setStatus("SUCCEEDED");
        outbox.setRawResponse(truncate(rawResponse, 8000));
        outbox.setLastError(null);
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);
        return null;
    }

    @Transactional
    public RefundOutcome autoRefundOnSupplierFailure(ClaimedJob job,
                                                     String customerReason,
                                                     String adminDetail,
                                                     String rawResponse,
                                                     SupplierApiDtos.RemoteProduct latestRemoteProduct) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return null;

        OrderTable order = orderRepository.findByIdForUpdate(job.orderId()).orElse(null);
        if (order == null) return null;

        // Cập nhật ngay giá/tồn kho sản phẩm theo dữ liệu nóng vừa phát hiện
        if (latestRemoteProduct != null && job.productId() != null) {
            Product product = productRepository.findById(job.productId()).orElse(null);
            SupplierConfig config = supplierConfigRepository.findById(job.supplierId()).orElse(null);
            if (product != null && config != null) {
                supplierSyncService.applyRemoteProductToLocal(product, config, latestRemoteProduct, LocalDateTime.now());
                productRepository.save(product);
            }
        }

        return refundOrderLocked(outbox, order, customerReason, adminDetail, rawResponse, latestRemoteProduct);
    }

    @Transactional
    public String markReviewRequired(ClaimedJob job, String reason, String externalRef, String rawResponse) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return null;
        if (externalRef != null && !externalRef.isBlank()) {
            outbox.setExternalOrderRef(externalRef);
        }
        return markReviewRequiredLocked(outbox, job.orderId(), reason, rawResponse);
    }

    private String markReviewRequiredLocked(SupplierFulfillmentOutbox outbox, Long orderId, String reason, String rawResponse) {
        outbox.setStatus("REVIEW_REQUIRED");
        outbox.setLastError(truncate(reason, 2000));
        if (rawResponse != null) {
            outbox.setRawResponse(truncate(rawResponse, 8000));
        }
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);

        OrderTable order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order != null) {
            if (outbox.getExternalOrderRef() != null) {
                order.setExternalOrderRef(outbox.getExternalOrderRef());
            }
            order.setStatus("SUPPLIER_REVIEW_REQUIRED");
            appendAdminNote(order, "[CẦN KIỂM TRA NGUỒN] " + reason);
            orderRepository.save(order);

            String alert = "Đơn #" + order.getOrderCode() + " cần kiểm tra giao dịch bên nguồn: " + reason;
            notificationService.createNotification("Cần kiểm tra đơn nguồn hàng", alert, "SUPPLIER", order.getOrderCode());
            return alert;
        }
        return reason;
    }

    private RefundOutcome refundOrderLocked(SupplierFulfillmentOutbox outbox,
                                            OrderTable order,
                                            String customerReason,
                                            String adminDetail,
                                            String rawResponse,
                                            SupplierApiDtos.RemoteProduct latestRemote) {
        if ("REFUNDED".equals(order.getStatus()) || "COMPLETED".equals(order.getStatus())) {
            outbox.setStatus("REFUNDED");
            outbox.setLockToken(null);
            outbox.setLockedUntil(null);
            fulfillmentRepository.save(outbox);
            return null;
        }

        String effectiveCustomerReason = CUSTOMER_SUPPLIER_ERROR_REASON;
        Long customerTgId = resolveCustomerTelegramId(order);
        BigDecimal refundAmount = order.getTotalAmount() != null ? order.getTotalAmount() : BigDecimal.ZERO;
        WalletTransaction refundTx = null;

        if (customerTgId != null && refundAmount.signum() > 0) {
            refundTx = walletService.refundToWallet(
                    customerTgId,
                    refundAmount,
                    order,
                    "SUPPLIER_AUTO_REFUND_" + order.getId(),
                    "Hoàn tiền tự động đơn " + order.getOrderCode() + ": " + effectiveCustomerReason
            );
            decreaseCustomerSpent(customerTgId, refundAmount);
        }

        int releasedVouchers = voucherService.releaseUsageForOrder(order.getId());
        String voucherCode = releasedVouchers > 0 ? order.getVoucherCode() : null;

        order.setStatus("REFUNDED");
        appendAdminNote(order, "[TỰ ĐỘNG HOÀN TIỀN NGUỒN] " + adminDetail);
        orderRepository.save(order);

        outbox.setStatus("REFUNDED");
        outbox.setLastError(truncate(adminDetail, 2000));
        if (rawResponse != null) {
            outbox.setRawResponse(truncate(rawResponse, 8000));
        }
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);

        String adminMsg = String.format(
                "Đơn #%s (%sđ) đã TỰ ĐỘNG HOÀN TIỀN vào ví khách. Lý do: %s",
                order.getOrderCode(),
                String.format("%,d", refundAmount.longValue()),
                adminDetail
        );
        notificationService.createNotification("Hoàn tiền tự động (Nguồn API)", adminMsg, "SUPPLIER", order.getOrderCode());

        BigDecimal newBalance = (refundTx != null && refundTx.getBalanceAfter() != null)
                ? refundTx.getBalanceAfter()
                : (customerTgId != null ? walletService.getBalance(customerTgId) : BigDecimal.ZERO);

        return new RefundOutcome(
                true,
                customerTgId,
                order.getOrderCode(),
                refundAmount,
                newBalance,
                releasedVouchers > 0,
                voucherCode,
                effectiveCustomerReason,
                adminMsg
        );
    }

    private SupplierFulfillmentOutbox lockOwnedOutbox(Long outboxId, String lockToken) {
        SupplierFulfillmentOutbox outbox = fulfillmentRepository.findByIdForUpdate(outboxId).orElse(null);
        if (outbox == null || !"PROCESSING".equals(outbox.getStatus()) || !lockToken.equals(outbox.getLockToken())) {
            return null;
        }
        return outbox;
    }

    private Long resolveCustomerTelegramId(OrderTable order) {
        if (order.getCustomerTelegramId() != null) return order.getCustomerTelegramId();
        return order.getCustomer() != null ? order.getCustomer().getTelegramId() : null;
    }

    private void decreaseCustomerSpent(Long telegramId, BigDecimal amount) {
        if (telegramId == null || amount == null || amount.signum() <= 0) return;
        customerRepository.findByTelegramId(telegramId).ifPresent(c -> {
            BigDecimal current = c.getTotalSpent() != null ? c.getTotalSpent() : BigDecimal.ZERO;
            BigDecimal next = current.subtract(amount);
            c.setTotalSpent(next.signum() >= 0 ? next : BigDecimal.ZERO);
            customerRepository.save(c);
        });
    }

    private void appendAdminNote(OrderTable order, String note) {
        String existing = order.getAdminNote();
        order.setAdminNote(existing == null || existing.isBlank() ? note : existing + "\n" + note);
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return null;
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}
