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
import com.botshop.supplier.dto.LeHaiApiDtos;
import com.botshop.supplier.dto.QuangTrucApiDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.entity.SupplierFulfillmentOutbox;
import com.botshop.supplier.entity.SupplierSeat;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.supplier.repository.SupplierFulfillmentOutboxRepository;
import com.botshop.supplier.repository.SupplierSeatRepository;
import com.botshop.voucher.service.VoucherService;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.service.WalletService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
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
            BigDecimal actualCostVnd,
            String inviteEmails,
            String renewTargetOrderRef,
            Integer renewMonths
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
                    customerTelegramId, null, null, null, null, null, null);
        }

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
                Long customerTelegramId,
                String externalProductKey,
                String externalVariantKey,
                BigDecimal actualCostVnd
        ) {
            this(outboxId, orderId, orderCode, supplierId, fulfillmentType, previousStatus, lockToken,
                    expectedMaxCostVnd, soldTotalVnd, externalOrderRef, attemptCount, orderItemId,
                    productId, externalProductId, quantity, buffOrdersText, buffTotalBillions,
                    customerTelegramId, externalProductKey, externalVariantKey, actualCostVnd,
                    null, null, null);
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
    private final SupplierSeatRepository supplierSeatRepository;

    public SupplierFulfillmentTxService(SupplierFulfillmentOutboxRepository fulfillmentRepository,
                                        SupplierConfigRepository supplierConfigRepository,
                                        OrderRepository orderRepository,
                                        OrderItemRepository orderItemRepository,
                                        ProductRepository productRepository,
                                        AccountRepository accountRepository,
                                        DeliveryOutboxRepository deliveryOutboxRepository,
                                        WalletService walletService,
                                        VoucherService voucherService,
                                        TelegramCustomerRepository customerRepository,
                                        NotificationService notificationService,
                                        DeliveryContentBuilder deliveryContentBuilder,
                                        SupplierSyncService supplierSyncService) {
        this(fulfillmentRepository, supplierConfigRepository, orderRepository, orderItemRepository,
                productRepository, accountRepository, deliveryOutboxRepository, walletService, voucherService,
                customerRepository, notificationService, deliveryContentBuilder, supplierSyncService, null);
    }

    @Autowired
    public SupplierFulfillmentTxService(SupplierFulfillmentOutboxRepository fulfillmentRepository,
                                        SupplierConfigRepository supplierConfigRepository,
                                        OrderRepository orderRepository,
                                        OrderItemRepository orderItemRepository,
                                        ProductRepository productRepository,
                                        AccountRepository accountRepository,
                                        DeliveryOutboxRepository deliveryOutboxRepository,
                                        WalletService walletService,
                                        VoucherService voucherService,
                                        TelegramCustomerRepository customerRepository,
                                        NotificationService notificationService,
                                        DeliveryContentBuilder deliveryContentBuilder,
                                        SupplierSyncService supplierSyncService,
                                        @Autowired(required = false) SupplierSeatRepository supplierSeatRepository) {
        this.fulfillmentRepository = fulfillmentRepository;
        this.supplierConfigRepository = supplierConfigRepository;
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.productRepository = productRepository;
        this.accountRepository = accountRepository;
        this.deliveryOutboxRepository = deliveryOutboxRepository;
        this.walletService = walletService;
        this.voucherService = voucherService;
        this.customerRepository = customerRepository;
        this.notificationService = notificationService;
        this.deliveryContentBuilder = deliveryContentBuilder;
        this.supplierSyncService = supplierSyncService;
        this.supplierSeatRepository = supplierSeatRepository;
    }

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
            if ("BUY_PRODUCT".equals(outbox.getFulfillmentType()) || "RENEW_ACCOUNT".equals(outbox.getFulfillmentType())) {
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
                    outbox.getActualCostVnd(),
                    order.getInviteEmails(),
                    order.getRenewTargetOrderRef(),
                    order.getRenewMonths()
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
                if (job.orderItemId() != null) {
                    orderItemRepository.findById(job.orderItemId()).ifPresent(item -> {
                        item.setCostTotal(actualCostVnd);
                        orderItemRepository.save(item);
                    });
                }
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
    public void rescheduleQuangTrucPolling(ClaimedJob job, String errorNote) {
        rescheduleAsyncInvitePolling(job,
                "Đơn mời email QuangTruc (" + job.externalOrderRef()
                        + ") quá thời gian chờ hoàn tất sau 60 lần kiểm tra. Vui lòng kiểm tra /api/v1/orders trên nguồn!",
                errorNote);
    }

    @Transactional
    public void rescheduleLeHaiPolling(ClaimedJob job, String errorNote) {
        rescheduleAsyncInvitePolling(job,
                "Đơn mời email ChatGPT Business LeHaiPremium (" + job.externalOrderRef()
                        + ") quá thời gian chờ hoàn tất sau 60 lần kiểm tra. Vui lòng kiểm tra trạng thái đơn trên LeHaiPremium!",
                errorNote);
    }

    private void rescheduleAsyncInvitePolling(ClaimedJob job, String timeoutMessage, String errorNote) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return;

        int nextCount = (outbox.getAttemptCount() != null ? outbox.getAttemptCount() : 0) + 1;
        if (nextCount >= 60) {
            markReviewRequiredLocked(outbox, job.orderId(), timeoutMessage, null);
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
    public RefundOutcome completeQuangTrucOrderDone(ClaimedJob job,
                                                   QuangTrucApiDtos.OrderData orderData,
                                                   BigDecimal actualCostVnd,
                                                   String rawResponse) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return null;

        OrderTable order = orderRepository.findByIdForUpdate(job.orderId()).orElse(null);
        if (order == null) return null;

        OrderItem item = job.orderItemId() != null ? orderItemRepository.findById(job.orderItemId()).orElse(null) : null;
        Product product = item != null ? item.getProduct() : null;
        Long customerTgId = resolveCustomerTelegramId(order);

        String status = orderData.getStatus() != null ? orderData.getStatus().toLowerCase() : "";
        if ("failed".equals(status)) {
            markReviewRequiredLocked(outbox, order.getId(),
                    "Đơn mời email QuangTruc (" + orderData.getOrderId() + ") báo trạng thái failed cần đối soát tay với nguồn.",
                    rawResponse);
            return null;
        }

        List<QuangTrucApiDtos.DeliveryEntry> deliveries = orderData.getDeliveries() != null
                ? orderData.getDeliveries()
                : List.of();
        int deliveredCount = 0;
        int failedCount = 0;
        for (QuangTrucApiDtos.DeliveryEntry d : deliveries) {
            String dst = d.getStatus() != null ? d.getStatus().toLowerCase() : "";
            if ("delivered".equals(dst)) {
                deliveredCount++;
            } else {
                failedCount++;
            }
        }
        int totalEntries = deliveries.size();
        if (totalEntries == 0) {
            if ("delivered".equals(status)) {
                deliveredCount = job.quantity() != null ? job.quantity() : 1;
                totalEntries = deliveredCount;
            } else if ("refunded".equals(status) || "cancelled".equals(status)) {
                failedCount = job.quantity() != null ? job.quantity() : 1;
                totalEntries = failedCount;
            }
        }

        // Toàn bộ email đều thất bại/hoàn tiền -> hoàn 100% vào ví khách
        if (deliveredCount == 0 && (failedCount > 0 || "refunded".equals(status) || "cancelled".equals(status))) {
            String detail = "QuangTruc không mời được email nào (order_id=" + orderData.getOrderId() + ", status=" + status + ")";
            return refundOrderLocked(outbox, order, CUSTOMER_SUPPLIER_ERROR_REASON, detail, rawResponse, null);
        }

        LocalDateTime now = LocalDateTime.now();
        // Lưu từng ghế đã mời thành công vào supplier_seat (để khách bấm gia hạn 1/3/6 tháng) & Account SOLD
        for (QuangTrucApiDtos.DeliveryEntry d : deliveries) {
            String dst = d.getStatus() != null ? d.getStatus().toLowerCase() : "";
            if (!"delivered".equals(dst)) continue;
            String remoteId = d.getCurrentOrderId() != null && !d.getCurrentOrderId().isBlank()
                    ? d.getCurrentOrderId().trim()
                    : (d.getOrderId() != null ? d.getOrderId().trim() : orderData.getOrderId());
            String email = d.getEmail() != null ? d.getEmail().trim().toLowerCase() : "";
            if (supplierSeatRepository != null && customerTgId != null && remoteId != null && !remoteId.isBlank() && !email.isBlank()) {
                SupplierSeat seat = supplierSeatRepository.findBySupplierIdAndRemoteOrderId(job.supplierId(), remoteId)
                        .orElseGet(() -> SupplierSeat.builder()
                                .supplierId(job.supplierId())
                                .remoteOrderId(remoteId)
                                .build());
                seat.setProductId(job.productId());
                seat.setLocalOrderId(order.getId());
                seat.setCustomerTelegramId(customerTgId);
                seat.setEmail(email);
                seat.setStatus("active");
                seat.setExpiresAt(d.getExpiresAt());
                seat.setLastExpiryNotifiedStage(null);
                supplierSeatRepository.save(seat);
            }
            if (product != null && item != null) {
                String summaryLine = email + (d.getExpiresAt() != null ? (" | HSD: " + d.getExpiresAt()) : "");
                Account acc = Account.builder()
                        .product(product)
                        .accountData(List.of(summaryLine))
                        .credentialFingerprint(null)
                        .status("SOLD")
                        .orderItem(item)
                        .importSource("EXTERNAL_API")
                        .soldAt(now)
                        .build();
                accountRepository.save(acc);
            }
        }

        BigDecimal partialRefund = BigDecimal.ZERO;
        if (failedCount > 0 && totalEntries > 0 && customerTgId != null
                && order.getTotalAmount() != null && order.getTotalAmount().signum() > 0) {
            partialRefund = order.getTotalAmount()
                    .multiply(BigDecimal.valueOf(failedCount))
                    .divide(BigDecimal.valueOf(totalEntries), 0, RoundingMode.CEILING);
            if (partialRefund.compareTo(order.getTotalAmount()) > 0) {
                partialRefund = order.getTotalAmount();
            }
            if (partialRefund.signum() > 0) {
                walletService.refundToWallet(
                        customerTgId,
                        partialRefund,
                        order,
                        "PARTIAL_REFUND_QT_" + order.getId(),
                        "Hoàn tiền email mời thất bại đơn " + order.getOrderCode() + " (" + failedCount + "/" + totalEntries + " email)"
                );
                decreaseCustomerSpent(customerTgId, partialRefund);
                appendAdminNote(order, String.format(
                        "[MỜI LỖI 1 PHẦN] Thành công %d/%d email. Đã tự hoàn %,dđ vào ví khách.",
                        deliveredCount, totalEntries, partialRefund.longValue()));
                notificationService.createNotification(
                        "Đơn QuangTruc giao một phần",
                        String.format("Đơn %s (remote %s): %d thành công, %d thất bại. Đã tự hoàn %,dđ vào ví khách.",
                                order.getOrderCode(), orderData.getOrderId(), deliveredCount, failedCount, partialRefund.longValue()),
                        "SUPPLIER",
                        order.getOrderCode()
                );
                if (supplierSyncService != null) {
                    final String partialAlert = String.format(
                            "⚠️ *ĐƠN QUANGTRUC GIAO MỘT PHẦN*\n\n"
                                    + "• *Mã đơn:* `%s`\n"
                                    + "• *Mã nguồn:* `%s`\n"
                                    + "• *Kết quả:* %d thành công, *%d thất bại*\n"
                                    + "• *Tự hoàn ví khách:* *%,dđ*",
                            order.getOrderCode(),
                            orderData.getOrderId() != null ? orderData.getOrderId() : "—",
                            deliveredCount,
                            failedCount,
                            partialRefund.longValue());
                    if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                                new org.springframework.transaction.support.TransactionSynchronization() {
                                    @Override
                                    public void afterCommit() {
                                        java.util.concurrent.CompletableFuture.runAsync(
                                                () -> supplierSyncService.sendAdminTelegramAlert(partialAlert));
                                    }
                                });
                    } else {
                        supplierSyncService.sendAdminTelegramAlert(partialAlert);
                    }
                }
            }
        }

        BigDecimal effectiveCost = actualCostVnd != null ? actualCostVnd : orderData.getAmountVnd();
        if (effectiveCost != null && failedCount > 0 && totalEntries > 0) {
            // Nguồn tự hoàn phần email lỗi nên giá vốn thực tế tỷ lệ theo số email thành công
            effectiveCost = effectiveCost.multiply(BigDecimal.valueOf(deliveredCount))
                    .divide(BigDecimal.valueOf(totalEntries), 0, RoundingMode.HALF_UP);
        }

        order.setExternalOrderRef(orderData.getOrderId());
        if (effectiveCost != null) {
            order.setSupplierCostTotal(effectiveCost);
            order.setCostTotal(effectiveCost);
            if (item != null) {
                item.setCostTotal(effectiveCost);
                orderItemRepository.save(item);
            }
        }
        order.setStatus("DELIVERY_PENDING");
        orderRepository.save(order);

        StringBuilder html = new StringBuilder();
        html.append("📧 <b>KẾT QUẢ GỬI LỜI MỜI CHATGPT BUSINESS</b>\n\n");
        html.append(deliveryContentBuilder.orderHeader(order));
        if (!deliveries.isEmpty()) {
            for (QuangTrucApiDtos.DeliveryEntry d : deliveries) {
                boolean ok = "delivered".equalsIgnoreCase(d.getStatus());
                html.append(ok ? "✅ " : "❌ ")
                        .append("<code>").append(escapeHtml(d.getEmail() != null ? d.getEmail() : "")).append("</code>");
                if (ok) {
                    html.append(" — Đã gửi lời mời");
                    if (d.getExpiresAt() != null && !d.getExpiresAt().isBlank()) {
                        html.append(" (HSD: <b>").append(escapeHtml(d.getExpiresAt())).append("</b>)");
                    }
                } else {
                    html.append(" — Thất bại");
                    if (d.getError() != null && !d.getError().isBlank()) {
                        html.append(" (<i>").append(escapeHtml(d.getError())).append("</i>)");
                    }
                }
                html.append("\n");
            }
        } else if (order.getInviteEmails() != null) {
            html.append("✅ Đã gửi lời mời tới: <code>").append(escapeHtml(order.getInviteEmails())).append("</code>\n");
        }
        html.append("\n📌 <b>Hướng dẫn:</b> Vui lòng kiểm tra hộp thư đến (và mục Spam/Quảng cáo) của email trên để bấm <b>Chấp nhận lời mời</b> vào Workspace ChatGPT Business.\n");
        html.append("🔄 <i>Gần hết hạn bạn có thể bấm nút Gia hạn trực tiếp trên Bot để cộng thêm 1/3/6 tháng!</i>\n");
        if (partialRefund.signum() > 0) {
            html.append("\n💰 <b>Hoàn tiền phần lỗi:</b> +")
                    .append(String.format("%,d", partialRefund.longValue()))
                    .append("đ đã được cộng vào <b>Ví Bot</b> của bạn.\n");
        }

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
        } else {
            order.setStatus("DELIVERY_REVIEW_REQUIRED");
            orderRepository.save(order);
        }

        outbox.setStatus("SUCCEEDED");
        outbox.setExternalOrderRef(orderData.getOrderId());
        if (effectiveCost != null) {
            outbox.setActualCostVnd(effectiveCost);
        }
        outbox.setRawResponse(truncate(rawResponse, 8000));
        outbox.setLastError(null);
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);
        return null;
    }

    @Transactional
    public RefundOutcome completeLeHaiChatGptBusinessOrderDone(ClaimedJob job,
                                                               LeHaiApiDtos.ChatGptBusinessOrderResponse orderRes,
                                                               BigDecimal actualCostVnd,
                                                               String rawResponse) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return null;

        OrderTable order = orderRepository.findByIdForUpdate(job.orderId()).orElse(null);
        if (order == null) return null;

        OrderItem item = job.orderItemId() != null ? orderItemRepository.findById(job.orderItemId()).orElse(null) : null;
        Product product = item != null ? item.getProduct() : null;
        Long customerTgId = resolveCustomerTelegramId(order);

        String status = orderRes.getStatus() != null ? orderRes.getStatus().trim().toLowerCase() : "";
        if ("manual_review".equals(status)) {
            markReviewRequiredLocked(outbox, order.getId(),
                    "Đơn ChatGPT Business LeHaiPremium (" + orderRes.getOrderCode()
                            + ") báo manual_review: " + (orderRes.getMessage() != null ? orderRes.getMessage() : "Cần kiểm tra thủ công"),
                    rawResponse);
            return null;
        }

        List<LeHaiApiDtos.ChatGptBusinessInvitation> invitations = orderRes.getInvitations() != null
                ? orderRes.getInvitations()
                : List.of();
        int invitedCount = 0;
        int failedCount = 0;
        int manualReviewCount = 0;
        for (LeHaiApiDtos.ChatGptBusinessInvitation inv : invitations) {
            String ist = inv.getStatus() != null ? inv.getStatus().trim().toLowerCase() : "";
            if ("invited".equals(ist)) {
                invitedCount++;
            } else if ("manual_review".equals(ist)) {
                manualReviewCount++;
            } else if ("failed".equals(ist)) {
                failedCount++;
            }
        }
        int totalEntries = invitations.size();
        if (totalEntries == 0) {
            int qty = job.quantity() != null ? job.quantity() : 1;
            if ("completed".equals(status)) {
                invitedCount = qty;
                totalEntries = qty;
            } else if ("refunded".equals(status) || "failed".equals(status)) {
                failedCount = qty;
                totalEntries = qty;
            }
        }

        if (invitedCount == 0 && manualReviewCount > 0) {
            markReviewRequiredLocked(outbox, order.getId(),
                    "Đơn ChatGPT Business LeHaiPremium (" + orderRes.getOrderCode() + ") có lời mời ở trạng thái manual_review.",
                    rawResponse);
            return null;
        }

        if (invitedCount == 0 && (failedCount > 0 || "refunded".equals(status) || "failed".equals(status))) {
            String detail = "LeHaiPremium không mời được email nào (orderCode=" + orderRes.getOrderCode()
                    + ", status=" + status + ", msg=" + (orderRes.getMessage() != null ? orderRes.getMessage() : "") + ")";
            return refundOrderLocked(outbox, order, CUSTOMER_SUPPLIER_ERROR_REASON, detail, rawResponse, null);
        }

        LocalDateTime now = LocalDateTime.now();
        if (product != null && item != null) {
            for (LeHaiApiDtos.ChatGptBusinessInvitation inv : invitations) {
                if (!"invited".equalsIgnoreCase(inv.getStatus())) continue;
                String email = inv.getEmail() != null ? inv.getEmail().trim().toLowerCase() : "";
                if (email.isBlank()) continue;
                Account acc = Account.builder()
                        .product(product)
                        .accountData(List.of(email))
                        .credentialFingerprint(null)
                        .status("SOLD")
                        .orderItem(item)
                        .importSource("EXTERNAL_API")
                        .soldAt(now)
                        .build();
                accountRepository.save(acc);
            }
        }

        BigDecimal partialRefund = BigDecimal.ZERO;
        if (failedCount > 0 && manualReviewCount == 0 && totalEntries > 0 && customerTgId != null
                && order.getTotalAmount() != null && order.getTotalAmount().signum() > 0) {
            partialRefund = order.getTotalAmount()
                    .multiply(BigDecimal.valueOf(failedCount))
                    .divide(BigDecimal.valueOf(totalEntries), 0, RoundingMode.CEILING);
            if (partialRefund.compareTo(order.getTotalAmount()) > 0) {
                partialRefund = order.getTotalAmount();
            }
            if (partialRefund.signum() > 0) {
                walletService.refundToWallet(
                        customerTgId,
                        partialRefund,
                        order,
                        "PARTIAL_REFUND_LH_" + order.getId(),
                        "Hoàn tiền email mời thất bại đơn " + order.getOrderCode() + " (" + failedCount + "/" + totalEntries + " email)"
                );
                decreaseCustomerSpent(customerTgId, partialRefund);
                appendAdminNote(order, String.format(
                        "[LEHAI MỜI LỖI 1 PHẦN] Thành công %d/%d email. Đã tự hoàn %,dđ vào ví khách.",
                        invitedCount, totalEntries, partialRefund.longValue()));
                notificationService.createNotification(
                        "Đơn LeHaiPremium giao một phần",
                        String.format("Đơn %s (remote %s): %d thành công, %d thất bại. Đã tự hoàn %,dđ vào ví khách.",
                                order.getOrderCode(), orderRes.getOrderCode(), invitedCount, failedCount, partialRefund.longValue()),
                        "SUPPLIER",
                        order.getOrderCode()
                );
                dispatchPostCommitAdminAlert(String.format(
                        "⚠️ *ĐƠN LEHAIPREMIUM GIAO MỘT PHẦN*\n\n"
                                + "• *Mã đơn:* `%s`\n"
                                + "• *Mã nguồn:* `%s`\n"
                                + "• *Kết quả:* %d thành công, *%d thất bại*\n"
                                + "• *Tự hoàn ví khách:* *%,dđ*",
                        order.getOrderCode(),
                        orderRes.getOrderCode() != null ? orderRes.getOrderCode() : "—",
                        invitedCount,
                        failedCount,
                        partialRefund.longValue()));
            }
        } else if (manualReviewCount > 0) {
            appendAdminNote(order, String.format(
                    "[LEHAI CẦN KIỂM TRA] %d/%d email mời cần duyệt tay (manual_review).",
                    manualReviewCount, totalEntries));
            dispatchPostCommitAdminAlert(String.format(
                    "⚠️ *ĐƠN LEHAIPREMIUM CÓ EMAIL MANUAL_REVIEW*\n\n"
                            + "• *Mã đơn:* `%s`\n"
                            + "• *Mã nguồn:* `%s`\n"
                            + "• *Kết quả:* %d đã mời, *%d manual_review*, %d thất bại",
                    order.getOrderCode(),
                    orderRes.getOrderCode() != null ? orderRes.getOrderCode() : "—",
                    invitedCount, manualReviewCount, failedCount));
        }

        BigDecimal effectiveCost = actualCostVnd != null ? actualCostVnd : orderRes.getAmount();
        if (effectiveCost != null && failedCount > 0 && manualReviewCount == 0 && totalEntries > 0) {
            effectiveCost = effectiveCost.multiply(BigDecimal.valueOf(invitedCount))
                    .divide(BigDecimal.valueOf(totalEntries), 0, RoundingMode.HALF_UP);
        }

        order.setExternalOrderRef(orderRes.getOrderCode());
        if (effectiveCost != null) {
            order.setSupplierCostTotal(effectiveCost);
            order.setCostTotal(effectiveCost);
            if (item != null) {
                item.setCostTotal(effectiveCost);
                orderItemRepository.save(item);
            }
        }
        order.setStatus("DELIVERY_PENDING");
        orderRepository.save(order);

        StringBuilder html = new StringBuilder();
        html.append("📧 <b>KẾT QUẢ GỬI LỜI MỜI CHATGPT BUSINESS</b>\n\n");
        html.append(deliveryContentBuilder.orderHeader(order));
        if (!invitations.isEmpty()) {
            for (LeHaiApiDtos.ChatGptBusinessInvitation inv : invitations) {
                String ist = inv.getStatus() != null ? inv.getStatus().trim().toLowerCase() : "";
                boolean ok = "invited".equals(ist);
                boolean review = "manual_review".equals(ist);
                html.append(ok ? "✅ " : (review ? "⏳ " : "❌ "))
                        .append("<code>").append(escapeHtml(inv.getEmail() != null ? inv.getEmail() : "")).append("</code>")
                        .append(ok ? " — Đã gửi lời mời" : (review ? " — Đang xử lý thủ công" : " — Thất bại"))
                        .append("\n");
            }
        } else if (order.getInviteEmails() != null) {
            html.append("✅ Đã gửi lời mời tới: <code>").append(escapeHtml(order.getInviteEmails())).append("</code>\n");
        }
        html.append("\n📌 <b>Hướng dẫn:</b> Vui lòng kiểm tra hộp thư đến (và mục Spam/Quảng cáo) của email trên để bấm <b>Chấp nhận lời mời</b> vào Workspace ChatGPT Business.\n");
        if (partialRefund.signum() > 0) {
            html.append("\n💰 <b>Hoàn tiền phần lỗi:</b> +")
                    .append(String.format("%,d", partialRefund.longValue()))
                    .append("đ đã được cộng vào <b>Ví Bot</b> của bạn.\n");
        }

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
        } else {
            order.setStatus("DELIVERY_REVIEW_REQUIRED");
            orderRepository.save(order);
        }

        outbox.setStatus("SUCCEEDED");
        outbox.setExternalOrderRef(orderRes.getOrderCode());
        if (effectiveCost != null) {
            outbox.setActualCostVnd(effectiveCost);
        }
        outbox.setRawResponse(truncate(rawResponse, 8000));
        outbox.setLastError(null);
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);
        return null;
    }

    private void dispatchPostCommitAdminAlert(String alertText) {
        if (supplierSyncService == null || alertText == null) return;
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            java.util.concurrent.CompletableFuture.runAsync(
                                    () -> supplierSyncService.sendAdminTelegramAlert(alertText));
                        }
                    });
        } else {
            supplierSyncService.sendAdminTelegramAlert(alertText);
        }
    }

    @Transactional
    public void completeQuangTrucRenewalDone(ClaimedJob job,
                                            QuangTrucApiDtos.RenewResponse renewRes,
                                            BigDecimal actualCostVnd,
                                            String rawResponse) {
        SupplierFulfillmentOutbox outbox = lockOwnedOutbox(job.outboxId(), job.lockToken());
        if (outbox == null) return;

        OrderTable order = orderRepository.findByIdForUpdate(job.orderId()).orElse(null);
        if (order == null) return;

        OrderItem item = job.orderItemId() != null ? orderItemRepository.findById(job.orderItemId()).orElse(null) : null;
        Long customerTgId = resolveCustomerTelegramId(order);

        String newRemoteId = renewRes.getOrderId() != null ? renewRes.getOrderId().trim() : null;
        String prevRemoteId = renewRes.getPreviousOrderId() != null ? renewRes.getPreviousOrderId().trim() : job.renewTargetOrderRef();
        String email = renewRes.getEmail() != null && !renewRes.getEmail().isBlank()
                ? renewRes.getEmail().trim().toLowerCase()
                : (job.inviteEmails() != null ? job.inviteEmails().trim().toLowerCase() : "");
        int months = renewRes.getMonths() != null ? renewRes.getMonths() : (job.renewMonths() != null ? job.renewMonths() : 1);

        // Cập nhật supplier_seat sang remote_order_id mới & hạn dùng mới
        if (supplierSeatRepository != null && customerTgId != null && newRemoteId != null && !newRemoteId.isBlank()) {
            SupplierSeat seat = (prevRemoteId != null && !prevRemoteId.isBlank()
                    ? supplierSeatRepository.findBySupplierIdAndRemoteOrderId(job.supplierId(), prevRemoteId)
                    : java.util.Optional.<SupplierSeat>empty())
                    .or(() -> !email.isBlank()
                            ? supplierSeatRepository.findFirstBySupplierIdAndEmailIgnoreCaseOrderByUpdatedAtDesc(job.supplierId(), email)
                            : java.util.Optional.empty())
                    .orElseGet(() -> SupplierSeat.builder()
                            .supplierId(job.supplierId())
                            .customerTelegramId(customerTgId)
                            .email(email)
                            .build());
            seat.setProductId(job.productId());
            seat.setLocalOrderId(order.getId());
            seat.setCustomerTelegramId(customerTgId);
            if (!email.isBlank()) seat.setEmail(email);
            seat.setRemoteOrderId(newRemoteId);
            seat.setStatus("active");
            seat.setExpiresAt(renewRes.getExpiresAt());
            seat.setLastExpiryNotifiedStage(null);
            supplierSeatRepository.save(seat);
        }

        order.setExternalOrderRef(newRemoteId);
        if (actualCostVnd != null) {
            order.setSupplierCostTotal(actualCostVnd);
            order.setCostTotal(actualCostVnd);
            if (item != null) {
                item.setCostTotal(actualCostVnd);
                orderItemRepository.save(item);
            }
        }
        order.setStatus("DELIVERY_PENDING");
        orderRepository.save(order);

        StringBuilder html = new StringBuilder();
        html.append("🔄 <b>GIA HẠN CHATGPT BUSINESS THÀNH CÔNG</b>\n\n");
        html.append(deliveryContentBuilder.orderHeader(order));
        html.append("• <b>Email:</b> <code>").append(escapeHtml(email)).append("</code>\n");
        html.append("• <b>Gói gia hạn:</b> +<b>").append(months).append(" tháng</b>\n");
        if (renewRes.getExpiresAt() != null && !renewRes.getExpiresAt().isBlank()) {
            html.append("• <b>Hạn sử dụng mới:</b> <b>").append(escapeHtml(renewRes.getExpiresAt())).append("</b>\n");
        }
        html.append("\n✅ Tài khoản của bạn đã được cộng thêm thời hạn tự động. Cảm ơn bạn đã tin tưởng shop!");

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
        } else {
            order.setStatus("DELIVERY_REVIEW_REQUIRED");
            orderRepository.save(order);
        }

        outbox.setStatus("SUCCEEDED");
        outbox.setExternalOrderRef(newRemoteId);
        outbox.setActualCostVnd(actualCostVnd);
        outbox.setRawResponse(truncate(rawResponse, 8000));
        outbox.setLastError(null);
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        fulfillmentRepository.save(outbox);

        if (renewRes.getNewBalanceVnd() != null) {
            supplierSyncService.updateCachedBalance(job.supplierId(), renewRes.getNewBalanceVnd());
        }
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
