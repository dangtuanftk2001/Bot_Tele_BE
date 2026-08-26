package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.common.dto.PageResponse;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.dto.TelegramCustomerDto;
import com.botshop.order.dto.OrderDetailDto;
import com.botshop.order.dto.OrderItemDto;
import com.botshop.order.dto.OrderListDto;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.specification.OrderSpecification;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.bot.BotMessageSender;
import com.botshop.notification.service.NotificationService;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.service.WalletService;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class OrderService {

    public enum ConfirmPaymentResult {
        DELIVERY_PENDING,
        MANUAL_PENDING,
        REVIEW_REQUIRED,
        ALREADY_PROCESSED
    }

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final AccountRepository accountRepository;
    private final ProductRepository productRepository;
    private final DeliveryOutboxRepository deliveryOutboxRepository;
    private final WalletService walletService;
    private final NotificationService notificationService;
    private final BotMessageSender messageSender;
    private final com.botshop.account.service.AccountReservationService accountReservationService;
    private final TelegramCustomerRepository customerRepository;
    private final com.botshop.voucher.service.VoucherService voucherService;

    public OrderService(OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        AccountRepository accountRepository,
                        ProductRepository productRepository,
                        DeliveryOutboxRepository deliveryOutboxRepository,
                        WalletService walletService,
                        NotificationService notificationService,
                        BotMessageSender messageSender,
                        com.botshop.account.service.AccountReservationService accountReservationService,
                        TelegramCustomerRepository customerRepository,
                        com.botshop.voucher.service.VoucherService voucherService) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.accountRepository = accountRepository;
        this.productRepository = productRepository;
        this.deliveryOutboxRepository = deliveryOutboxRepository;
        this.walletService = walletService;
        this.notificationService = notificationService;
        this.messageSender = messageSender;
        this.accountReservationService = accountReservationService;
        this.customerRepository = customerRepository;
        this.voucherService = voucherService;
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderListDto> getOrders(String keyword, String status, int page, int size) {
        Specification<OrderTable> spec = Specification.where(OrderSpecification.searchByKeyword(keyword))
                .and(OrderSpecification.filterByStatus(status));

        Pageable pageable = PageRequest.of(page, size);
        Page<OrderTable> orderPage = orderRepository.findAll(spec, pageable);

        Page<OrderListDto> dtoPage = orderPage.map(OrderListDto::fromEntity);
        return PageResponse.of(dtoPage);
    }

    @Transactional(readOnly = true)
    public OrderDetailDto getOrderById(Long id) {
        OrderTable order = orderRepository.findById(id).orElseThrow(() -> new RuntimeException("Order not found"));
        return convertToDetailDto(order);
    }

    private OrderDetailDto convertToDetailDto(OrderTable order) {
        List<OrderItemDto> itemDtos = new ArrayList<>();
        List<OrderItem> items = orderItemRepository.findByOrderIdOrderByIdAsc(order.getId());
        for (OrderItem item : items) {
            List<Account> accounts = accountRepository.findByOrderItemId(item.getId());
            
            // 1. deliveredAccounts: Chỉ lấy các tài khoản đã SOLD
            List<List<String>> deliveredData = accounts.stream()
                    .filter(acc -> "SOLD".equals(acc.getStatus()))
                    .map(Account::getAccountData)
                    .collect(java.util.stream.Collectors.toList());

            // 2. reservedAccounts: Lấy các tài khoản đang RESERVED
            String formatString = item.getProduct() != null ? item.getProduct().getAccountFormat() : null;
            List<String> schema = (formatString != null && !formatString.trim().isEmpty())
                    ? java.util.Arrays.stream(formatString.split("\\|")).map(String::trim).toList()
                    : List.of("Tài khoản", "Mật khẩu");

            List<com.botshop.order.dto.manual.ReservedAccountDto> reservedDtos = accounts.stream()
                    .filter(acc -> "RESERVED".equals(acc.getStatus()))
                    .map(acc -> new com.botshop.order.dto.manual.ReservedAccountDto(
                            acc.getId(),
                            item.getId(),
                            schema,
                            acc.getAccountData(),
                            "RESERVED"
                    ))
                    .collect(java.util.stream.Collectors.toList());

            itemDtos.add(OrderItemDto.builder()
                    .id(item.getId())
                    .productId(item.getProduct().getId())
                    .productName(item.getProduct().getName())
                    .quantity(item.getQuantity())
                    .unitPrice(item.getUnitPrice())
                    .subtotal(item.getSubtotal())
                    .deliveredAccounts(deliveredData)
                    .reservedAccounts(reservedDtos)
                    .build());
        }

        TelegramCustomerDto customerDto = null;
        if (order.getCustomer() != null) {
            customerDto = TelegramCustomerDto.fromEntity(order.getCustomer());
        } else if (order.getCustomerTelegramId() != null || order.getCustomerUsername() != null || order.getCustomerFullName() != null) {
            customerDto = TelegramCustomerDto.builder()
                    .telegramId(order.getCustomerTelegramId())
                    .username(order.getCustomerUsername())
                    .firstName(order.getCustomerFullName())
                    .isDeleted(true)
                    .build();
        }

        return OrderDetailDto.builder()
                .id(order.getId())
                .orderCode(order.getOrderCode())
                .customer(customerDto)
                .subtotalAmount(order.getSubtotalAmount())
                .feeAmount(order.getFeeAmount())
                .totalAmount(order.getTotalAmount())
                .discountAmount(order.getDiscountAmount())
                .voucherCode(order.getVoucherCode())
                .status(order.getStatus())
                .deliveryMode(order.getDeliveryMode())
                .paymentMethod(order.getPaymentMethod())
                .deliverySource(order.getDeliverySource())
                .manualDeliveryContent(order.getManualDeliveryContent())
                .manuallyDeliveredBy(order.getManuallyDeliveredBy())
                .manuallyDeliveredAt(order.getManuallyDeliveredAt())
                .adminNote(order.getAdminNote())
                .createdAt(order.getCreatedAt())
                .items(itemDtos)
                .build();
    }

    private String escapeTelegramHtml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @Transactional
    public ConfirmPaymentResult confirmPayment(String orderCode) {
        OrderTable order = orderRepository.findByOrderCodeForUpdate(orderCode)
                .orElseThrow(() -> new RuntimeException("Order not found: " + orderCode));

        if (!"PENDING".equals(order.getStatus())) {
            return ConfirmPaymentResult.ALREADY_PROCESSED;
        }

        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        boolean isAuto = "AUTO".equalsIgnoreCase(order.getDeliveryMode());

        if (isAuto) {
            StringBuilder credentialBuilder = new StringBuilder();
            for (OrderItem item : items) {
                // Lấy CHÍNH XÁC các account đã được RESERVED cho orderItem này khi checkout
                List<Account> reservedAccounts = accountRepository.findReservedByOrderItemIdForUpdate(item.getId());

                if (reservedAccounts.size() != item.getQuantity()) {
                    log.error("Order {}: reserved accounts count ({}) does not match quantity ({})",
                            orderCode, reservedAccounts.size(), item.getQuantity());
                    order.setStatus("PAID_REVIEW_REQUIRED");
                    orderRepository.save(order);
                    return ConfirmPaymentResult.REVIEW_REQUIRED;
                }

                String formatString = item.getProduct().getAccountFormat();
                String[] schema = (formatString != null && !formatString.trim().isEmpty())
                        ? formatString.split("\\|")
                        : new String[]{"Tài khoản", "Mật khẩu"};

                credentialBuilder.append("📦 <b>").append(escapeTelegramHtml(item.getProduct().getName()))
                        .append("</b> (x").append(item.getQuantity()).append("):\n");

                String displayType = item.getProduct() != null ? item.getProduct().getDisplayType() : "MULTI_LINE";
                boolean isSingleLine = "RAW".equalsIgnoreCase(displayType) || "SINGLE_LINE".equalsIgnoreCase(displayType);

                for (Account acc : reservedAccounts) {
                    acc.setStatus("SOLD");
                    acc.setSoldAt(LocalDateTime.now());
                    accountRepository.save(acc);

                    List<String> dataList = acc.getAccountData() != null ? acc.getAccountData() : List.of();
                    if (isSingleLine) {
                        String singleLine = String.join("|", dataList);
                        credentialBuilder.append("<code>").append(escapeTelegramHtml(singleLine)).append("</code>\n");
                    } else {
                        for (int j = 0; j < dataList.size(); j++) {
                            String label = j < schema.length ? schema[j] : ("Trường " + (j + 1));
                            String val = dataList.get(j);
                            credentialBuilder.append("• <b>").append(escapeTelegramHtml(label)).append(":</b> <code>")
                                    .append(escapeTelegramHtml(val)).append("</code>\n");
                        }
                        credentialBuilder.append("\n");
                    }
                }

                if (isSingleLine) {
                    credentialBuilder.append("\n");
                }

                // Đính kèm Hướng dẫn & Lưu ý sau mua của sản phẩm (nếu có cấu hình)
                java.util.Map<String, String> attributes = item.getProduct().getAttributes();
                if (attributes != null && !attributes.isEmpty()) {
                    credentialBuilder.append("📌 <b>Hướng dẫn & Lưu ý:</b>\n");
                    for (java.util.Map.Entry<String, String> entry : attributes.entrySet()) {
                        if (entry.getKey() != null && !entry.getKey().isBlank() 
                                && entry.getValue() != null && !entry.getValue().isBlank()) {
                            String key = escapeTelegramHtml(entry.getKey().trim());
                            String rawVal = entry.getValue().trim();
                            String[] lines = rawVal.split("\\r?\\n");

                            if (lines.length > 1) {
                                // Trường hợp nhiều dòng: Hiển thị tên mục rồi xuống dòng các gạch đầu dòng
                                credentialBuilder.append("• <b>").append(key).append(":</b>\n");
                                for (String line : lines) {
                                    String trimmedLine = line.trim();
                                    if (!trimmedLine.isEmpty()) {
                                        if (trimmedLine.startsWith("-") || trimmedLine.startsWith("•") 
                                                || trimmedLine.startsWith("*") || trimmedLine.matches("^\\d+\\..*")) {
                                            credentialBuilder.append(escapeTelegramHtml(trimmedLine)).append("\n");
                                        } else {
                                            credentialBuilder.append("- ").append(escapeTelegramHtml(trimmedLine)).append("\n");
                                        }
                                    }
                                }
                            } else {
                                // Trường hợp 1 dòng đơn lẻ
                                credentialBuilder.append("• <b>").append(key).append(":</b> ")
                                        .append(escapeTelegramHtml(rawVal))
                                        .append("\n");
                            }
                        }
                    }
                    credentialBuilder.append("\n");
                }
            }

            order.setStatus("DELIVERY_PENDING");
            orderRepository.save(order);

            Long customerTelegramId = order.getCustomerTelegramId();
            if (customerTelegramId == null && order.getCustomer() != null) {
                customerTelegramId = order.getCustomer().getTelegramId();
            }

            if (customerTelegramId != null) {
                DeliveryOutbox outbox = deliveryOutboxRepository.findByOrderId(order.getId())
                        .orElseGet(() -> DeliveryOutbox.builder()
                                .orderId(order.getId())
                                .customerTelegramId(order.getCustomerTelegramId() != null ? order.getCustomerTelegramId() : order.getCustomer().getTelegramId())
                                .credentialContent(credentialBuilder.toString())
                                .status("PENDING")
                                .build());
                outbox.setCredentialContent(credentialBuilder.toString());
                outbox.setStatus("PENDING");
                deliveryOutboxRepository.save(outbox);

                updateCustomerMetricsOnPayment(customerTelegramId, order.getTotalAmount());
                if (order.getVoucherId() != null && order.getDiscountAmount() != null && order.getDiscountAmount().compareTo(BigDecimal.ZERO) > 0) {
                    Long custId = order.getCustomer() != null ? order.getCustomer().getId() : null;
                    if (custId != null) {
                        voucherService.recordUsageWithLock(order.getVoucherId(), custId, order.getId(), order.getDiscountAmount());
                    }
                }
                return ConfirmPaymentResult.DELIVERY_PENDING;
            } else {
                order.setStatus("DELIVERY_REVIEW_REQUIRED");
                orderRepository.save(order);
                return ConfirmPaymentResult.REVIEW_REQUIRED;
            }
        } else {
            order.setStatus("PAID_MANUAL_PENDING");
            orderRepository.save(order);

            Long customerTelegramId = order.getCustomerTelegramId();
            if (customerTelegramId == null && order.getCustomer() != null) {
                customerTelegramId = order.getCustomer().getTelegramId();
            }
            if (customerTelegramId != null) {
                updateCustomerMetricsOnPayment(customerTelegramId, order.getTotalAmount());
                if (order.getVoucherId() != null && order.getDiscountAmount() != null && order.getDiscountAmount().compareTo(BigDecimal.ZERO) > 0) {
                    Long custId = order.getCustomer() != null ? order.getCustomer().getId() : null;
                    if (custId != null) {
                        voucherService.recordUsageWithLock(order.getVoucherId(), custId, order.getId(), order.getDiscountAmount());
                    }
                }
                sendManualOrderPaidTelegramNotification(customerTelegramId, order, items);
            }

            notificationService.createNotification(
                    "Đơn hàng thủ công mới",
                    "Đơn hàng #" + order.getOrderCode() + " đã thanh toán " + String.format("%,d", order.getTotalAmount().longValue()) + "đ. Vui lòng giao hàng cho khách!",
                    "ORDER_MANUAL",
                    order.getOrderCode()
            );

            return ConfirmPaymentResult.MANUAL_PENDING;
        }
    }

    @Transactional
    public OrderTable refundPaidOrder(Long orderId, String reason, String adminUsername) {
        // 1. Lock DeliveryOutbox FIRST (matching lock ordering of worker and other services)
        DeliveryOutbox outbox = deliveryOutboxRepository.findByOrderIdForUpdate(orderId).orElse(null);

        // 2. Lock OrderTable SECOND
        OrderTable order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng với ID: " + orderId));

        String currentStatus = order.getStatus();
        if ("REFUNDED".equals(currentStatus)) {
            throw new IllegalStateException("Đơn hàng này đã được hoàn tiền trước đó");
        }

        // 3. Reject refund if Outbox is in active or delivered state
        if (outbox != null) {
            String outboxStatus = outbox.getStatus();
            if ("PENDING".equals(outboxStatus) || "PROCESSING".equals(outboxStatus) || "SENT".equals(outboxStatus) || "SENT_REVIEW_REQUIRED".equals(outboxStatus)) {
                throw new IllegalStateException("Không thể hoàn tiền khi giao dịch gửi hàng đang ở trạng thái: " + outboxStatus + ". Vui lòng chờ hoàn tất hoặc kiểm tra lại!");
            }
        }

        // 4. Validate refundable order statuses (DELIVERY_PENDING is strictly excluded)
        List<String> refundableStatuses = List.of(
                "PAID_REVIEW_REQUIRED",
                "DELIVERY_FAILED",
                "PAID_MANUAL_PENDING",
                "DELIVERY_REVIEW_REQUIRED"
        );

        if (!refundableStatuses.contains(currentStatus)) {
            throw new IllegalStateException("Không thể hoàn tiền đơn hàng đang ở trạng thái: " + currentStatus);
        }

        // 5. Additional check for AUTO mode
        boolean isAuto = "AUTO".equalsIgnoreCase(order.getDeliveryMode());
        if (isAuto) {
            boolean isOutboxFailed = (outbox != null && "FAILED".equals(outbox.getStatus()));
            boolean isReviewWithoutOutbox = (outbox == null && ("PAID_REVIEW_REQUIRED".equals(currentStatus) || "DELIVERY_REVIEW_REQUIRED".equals(currentStatus)));
            if (!isOutboxFailed && !isReviewWithoutOutbox) {
                throw new IllegalStateException("Đơn hàng AUTO chỉ được hoàn tiền khi gửi hàng thất bại (FAILED) hoặc đơn ở diện kiểm tra chưa khởi tạo gửi");
            }
        }

        Long customerTelegramId = order.getCustomerTelegramId();
        if (customerTelegramId == null && order.getCustomer() != null) {
            customerTelegramId = order.getCustomer().getTelegramId();
        }

        if (customerTelegramId == null) {
            throw new IllegalStateException("Không tìm thấy Telegram ID của khách hàng để hoàn tiền vào ví");
        }

        // 6. Disable Delivery Outbox if present
        if (outbox != null) {
            outbox.setStatus("CANCELLED_REFUNDED");
            outbox.setLockToken(null);
            outbox.setLockedUntil(null);
            deliveryOutboxRepository.save(outbox);
        }

        // 7. Reconcile Stock / Credentials
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        if (items != null) {
            for (OrderItem item : items) {
                if (isAuto) {
                    List<Account> accounts = accountRepository.findByOrderItemIdForUpdate(item.getId());
                    for (Account acc : accounts) {
                        if ("SOLD".equals(acc.getStatus())) {
                            // Credential đã từng kích hoạt luồng gửi nhưng outbox thất bại => chuyển QUARANTINED để đảm bảo an toàn
                            acc.setStatus("QUARANTINED");
                            accountRepository.save(acc);
                        } else if ("RESERVED".equals(acc.getStatus())) {
                            // Chưa từng kích hoạt gửi hàng => an toàn để trả về AVAILABLE
                            acc.setStatus("AVAILABLE");
                            acc.setOrderItem(null);
                            accountRepository.save(acc);
                        }
                    }
                } else if ("MANUAL".equalsIgnoreCase(order.getDeliveryMode())) {
                    if (item.getProduct() != null) {
                        productRepository.releaseManualStock(item.getProduct().getId(), item.getQuantity());
                    }
                    accountReservationService.releaseReservedAccounts(List.of(item));
                }
            }
        }

        // 8. Hoàn trả 100% số tiền đơn hàng vào ví của khách
        BigDecimal refundAmount = order.getTotalAmount();
        String idempotencyKey = "REFUND_ORDER_" + order.getId();
        String refundReason = "Hoàn tiền đơn " + order.getOrderCode() + (reason != null && !reason.trim().isEmpty() ? (": " + reason.trim()) : " (Bởi Admin " + (adminUsername != null ? adminUsername : "") + ")");

        WalletTransaction refundTx = walletService.refundToWallet(
                customerTelegramId,
                refundAmount,
                order,
                idempotencyKey,
                refundReason
        );

        order.setStatus("REFUNDED");
        order.setAdminNote(reason != null && !reason.trim().isEmpty() ? reason.trim() : "Đã hoàn tiền vào ví bởi " + (adminUsername != null ? adminUsername : "Admin"));
        order = orderRepository.save(order);

        // Giảm lại metric tổng chi tiêu khi đơn hàng bị hoàn tiền
        updateCustomerMetricsOnRefund(customerTelegramId, refundAmount);

        // 9. Tạo thông báo nội bộ
        notificationService.createNotification(
                "Hoàn tiền đơn hàng",
                "Đơn hàng " + order.getOrderCode() + " đã được hoàn " + String.format("%,d", refundAmount.longValue()) + "đ vào ví khách hàng.",
                "REFUND",
                order.getOrderCode()
        );

        // 10. Gửi thông báo Telegram cho khách
        sendRefundTelegramNotification(customerTelegramId, order.getOrderCode(), refundAmount, reason, refundTx);

        return order;
    }

    private void updateCustomerMetricsOnPayment(Long customerTelegramId, BigDecimal amount) {
        if (customerTelegramId == null) {
            return;
        }
        try {
            customerRepository.findByTelegramId(customerTelegramId).ifPresent(c -> {
                BigDecimal currentSpent = c.getTotalSpent() != null ? c.getTotalSpent() : BigDecimal.ZERO;
                BigDecimal addAmount = (amount != null && amount.signum() > 0) ? amount : BigDecimal.ZERO;
                c.setTotalSpent(currentSpent.add(addAmount));
                c.setTotalOrders((c.getTotalOrders() != null ? c.getTotalOrders() : 0) + 1);
                customerRepository.save(c);
            });
        } catch (Exception ex) {
            log.error("Không thể cập nhật metrics thanh toán cho customer {}: {}", customerTelegramId, ex.getMessage());
        }
    }

    private void updateCustomerMetricsOnRefund(Long customerTelegramId, BigDecimal refundAmount) {
        if (customerTelegramId == null || refundAmount == null || refundAmount.signum() <= 0) {
            return;
        }
        try {
            customerRepository.findByTelegramId(customerTelegramId).ifPresent(c -> {
                BigDecimal currentSpent = c.getTotalSpent() != null ? c.getTotalSpent() : BigDecimal.ZERO;
                BigDecimal updatedSpent = currentSpent.subtract(refundAmount);
                c.setTotalSpent(updatedSpent.compareTo(BigDecimal.ZERO) >= 0 ? updatedSpent : BigDecimal.ZERO);
                customerRepository.save(c);
            });
        } catch (Exception ex) {
            log.error("Không thể cập nhật metrics hoàn tiền cho customer {}: {}", customerTelegramId, ex.getMessage());
        }
    }

    private void sendRefundTelegramNotification(Long customerTelegramId,
                                                String orderCode,
                                                BigDecimal refundAmount,
                                                String reason,
                                                WalletTransaction refundTx) {
        if (customerTelegramId == null || messageSender == null) {
            return;
        }
        try {
            BigDecimal currentBalance = (refundTx != null && refundTx.getBalanceAfter() != null)
                    ? refundTx.getBalanceAfter()
                    : walletService.getBalance(customerTelegramId);

            String reasonBlock = (reason != null && !reason.trim().isEmpty())
                    ? ("• *Lý do:* " + reason.trim() + "\n")
                    : "";

            String message = String.format(
                    "💰 *HOÀN TIỀN ĐƠN HÀNG THÀNH CÔNG!*\n\n"
                            + "• *Mã đơn hàng:* `%s`\n"
                            + "• *Số tiền hoàn:* *%,d đ*\n"
                            + "%s\n"
                            + "👉 Số tiền đã được hoàn trả trực tiếp vào *Ví Bot* của bạn.\n"
                            + "💵 *Số dư ví hiện tại:* *%,d đ*\n\n"
                            + "_Bạn có thể sử dụng số dư ví để mua các sản phẩm khác trên Shop!_",
                    orderCode,
                    refundAmount.longValue(),
                    reasonBlock,
                    currentBalance.longValue()
            );
            messageSender.sendMessageToUser(customerTelegramId, message);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo Refund cho customer {}: {}", customerTelegramId, ex.getMessage());
        }
    }

    private void sendManualOrderPaidTelegramNotification(Long customerTelegramId, OrderTable order, List<OrderItem> items) {
        if (customerTelegramId == null || messageSender == null) {
            return;
        }
        try {
            StringBuilder productInfo = new StringBuilder();
            if (items != null) {
                for (OrderItem item : items) {
                    productInfo.append("• *")
                            .append(item.getProduct().getName())
                            .append("* (x").append(item.getQuantity()).append(")\n");
                }
            }

            String message = String.format(
                    "✅ *THANH TOÁN ĐƠN HÀNG THÀNH CÔNG!*\n\n"
                            + "• *Mã đơn hàng:* `%s`\n"
                            + "• *Sản phẩm:*\n%s"
                            + "• *Tổng tiền:* *%,d đ*\n"
                            + "• *Hình thức:* Giao hàng thủ công\n\n"
                            + "⏳ _Đơn hàng của bạn đã được tiếp nhận và đang được xử lý. Admin sẽ gửi tài khoản trực tiếp qua tin nhắn này trong thời gian sớm nhất!_\n\n"
                            + "📞 _Nếu cần hỗ trợ gấp hoặc gửi thông tin đơn hàng, bạn có thể bấm nút liên hệ Admin bên dưới:_",
                    order.getOrderCode(),
                    productInfo.toString(),
                    order.getTotalAmount().longValue()
            );

            InlineKeyboardMarkup markup = messageSender.buildAdminContactKeyboard();
            messageSender.sendMessageWithMarkup(customerTelegramId, message, markup);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo đơn hàng thủ công cho customer {}: {}", customerTelegramId, ex.getMessage());
        }
    }
}
