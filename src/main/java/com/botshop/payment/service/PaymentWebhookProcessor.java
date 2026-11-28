package com.botshop.payment.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.AdminOrderTelegramNotifier;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.order.service.OrderService;
import com.botshop.order.util.OrderStatusLabels;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.repository.WalletTransactionRepository;
import com.botshop.wallet.service.WalletService;
import com.botshop.wallet.service.WalletTelegramNotifier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class PaymentWebhookProcessor {

    private final PaymentWebhookEventRepository webhookEventRepository;
    private final WalletService walletService;
    private final WalletTransactionRepository walletTransactionRepository;
    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final OrderCancellationService cancellationService;
    private final BotMessageSender messageSender;
    private final com.botshop.notification.service.NotificationService notificationService;
    private final AdminOrderTelegramNotifier adminOrderTelegramNotifier;
    private final WalletTelegramNotifier walletTelegramNotifier;

    // Chấp nhận khách/app ngân hàng thay "_" bằng dấu cách, gạch ngang, dấu chấm hoặc bỏ hẳn (ORD 1A2B3C4D, ORD-1A2B3C4D)
    // Mã nạp mới 12 hex, mã nạp cũ và mã đơn 8 hex: thử 12 trước để không cắt cụt mã nạp mới
    private static final Pattern PAYMENT_CODE_PATTERN = Pattern
            .compile("(?<![A-Z0-9])(NAP|ORD)[\\s_.\\-]?([A-F0-9]{12}|[A-F0-9]{8})(?![A-Z0-9])");

    private static final String DEFAULT_REVIEW_HINT = "Vào tab Đối soát thanh toán để Cộng ví hoặc Liên kết đơn.";

    public PaymentWebhookProcessor(PaymentWebhookEventRepository webhookEventRepository,
            WalletService walletService,
            WalletTransactionRepository walletTransactionRepository,
            OrderService orderService,
            OrderRepository orderRepository,
            OrderCancellationService cancellationService,
            BotMessageSender messageSender,
            com.botshop.notification.service.NotificationService notificationService) {
        this(webhookEventRepository, walletService, walletTransactionRepository, orderService, orderRepository,
                cancellationService, messageSender, notificationService, null, null);
    }

    @Autowired
    public PaymentWebhookProcessor(PaymentWebhookEventRepository webhookEventRepository,
            WalletService walletService,
            WalletTransactionRepository walletTransactionRepository,
            OrderService orderService,
            OrderRepository orderRepository,
            OrderCancellationService cancellationService,
            BotMessageSender messageSender,
            com.botshop.notification.service.NotificationService notificationService,
            @Autowired(required = false) AdminOrderTelegramNotifier adminOrderTelegramNotifier,
            @Autowired(required = false) WalletTelegramNotifier walletTelegramNotifier) {
        this.webhookEventRepository = webhookEventRepository;
        this.walletService = walletService;
        this.walletTransactionRepository = walletTransactionRepository;
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.cancellationService = cancellationService;
        this.messageSender = messageSender;
        this.notificationService = notificationService;
        this.adminOrderTelegramNotifier = adminOrderTelegramNotifier;
        this.walletTelegramNotifier = walletTelegramNotifier;
    }

    @Transactional
    public PaymentWebhookFacade.WebhookResult processWebhookInTransaction(BigDecimal amount, String content,
            String transactionId) {
        String cleanTxId = transactionId != null ? transactionId.trim() : "";
        PaymentWebhookEvent event = PaymentWebhookEvent.builder()
                .provider("SEPAY")
                .providerTransactionId(cleanTxId)
                .amount(amount)
                .status("PROCESSING")
                .rawContent(content)
                .build();
        event = webhookEventRepository.saveAndFlush(event);

        String upperContent = content != null ? content.toUpperCase() : "";
        Matcher matcher = PAYMENT_CODE_PATTERN.matcher(upperContent);
        List<String> codes = new ArrayList<>();
        while (matcher.find()) {
            String normalizedCode = matcher.group(1) + "_" + matcher.group(2);
            codes.add(normalizedCode);
        }

        if (codes.size() != 1) {
            event.setStatus("REVIEW_REQUIRED");
            event.setErrorCode(codes.isEmpty() ? "NO_PAYMENT_CODE" : "MULTIPLE_PAYMENT_CODES");
            webhookEventRepository.save(event);
            notifyReviewRequired(event, codes.isEmpty()
                    ? "không tìm thấy mã đơn/mã nạp trong nội dung chuyển khoản"
                    : "nội dung chuyển khoản chứa nhiều mã thanh toán");
            return PaymentWebhookFacade.WebhookResult.SUCCESS;
        }

        String matchedCode = codes.get(0);

        if (matchedCode.startsWith("NAP_")) {
            WalletTransaction tx = walletTransactionRepository
                    .findFirstByReferenceCodeAndTypeOrderByIdAsc(matchedCode, "DEPOSIT_REQUEST")
                    .orElse(null);
            if (tx != null) {
                Long customerTelegramId = tx.getWallet().getCustomer().getTelegramId();
                String customerUsername = tx.getWallet().getCustomer().getUsername();

                WalletTransaction depositTx = walletService.deposit(customerTelegramId, amount, matchedCode,
                        "SEPAY_DEP_" + cleanTxId);
                event.setStatus("COMPLETED");
                event.setReferenceCode(matchedCode);
                webhookEventRepository.save(event);

                // 1. Tạo thông báo cho Admin trên Web (bắn SSE real-time)
                String usernameDisplay = customerUsername != null ? "@" + customerUsername
                        : "ID: " + customerTelegramId;
                notificationService.createNotification(
                        "Nạp tiền thành công",
                        "Khách hàng " + usernameDisplay + " vừa nạp thành công "
                                + String.format("%,d", amount.longValue()) + "đ vào ví.",
                        "DEPOSIT",
                        matchedCode);

                // 2. Gửi tin nhắn Telegram cho khách hàng
                afterCommit(() -> sendDepositSuccessTelegramNotification(customerTelegramId, matchedCode, amount, depositTx));
            } else {
                event.setStatus("REVIEW_REQUIRED");
                event.setErrorCode("DEPOSIT_REQUEST_NOT_FOUND");
                webhookEventRepository.save(event);
                notifyReviewRequired(event, "không tìm thấy yêu cầu nạp tiền " + matchedCode);
            }
            return PaymentWebhookFacade.WebhookResult.SUCCESS;
        }

        if (matchedCode.startsWith("ORD_")) {
            OrderTable order = orderRepository.findByOrderCodeForUpdate(matchedCode).orElse(null);
            if (order == null) {
                event.setStatus("UNMATCHED");
                event.setErrorCode("ORDER_NOT_FOUND");
                webhookEventRepository.save(event);
                notifyReviewRequired(event, "không tìm thấy đơn hàng " + matchedCode);
                return PaymentWebhookFacade.WebhookResult.SUCCESS;
            }

            BigDecimal totalAmount = order.getTotalAmount();
            String status = order.getStatus();
            Long customerTelegramId = resolveCustomerTelegramId(order);

            // Đơn đã được Admin duyệt tay: giao dịch này rất có thể CHÍNH LÀ biên lai đã duyệt (webhook trễ/retry).
            // Tự cộng ví = khách vừa có hàng vừa có tiền -> bắt Admin đối soát.
            if (!"PENDING".equals(status) && Boolean.TRUE.equals(order.getPaymentConfirmedManually())) {
                appendAdminNote(order, String.format(
                        "Nhận %,dđ (GD %s) cho đơn đã được duyệt tay (mã GD duyệt: %s). Chưa cộng ví, chờ Admin đối soát.",
                        amount.longValue(), cleanTxId, order.getManualPaymentRef()));
                orderRepository.save(order);
                event.setStatus("REVIEW_REQUIRED");
                event.setErrorCode("ORDER_CONFIRMED_MANUALLY");
                event.setReferenceCode(matchedCode);
                webhookEventRepository.save(event);
                notifyReviewRequired(event, "đơn " + matchedCode + " đã được Admin duyệt tay trước đó",
                        "Nếu đây chính là giao dịch đã dùng để duyệt tay (mã " + order.getManualPaymentRef()
                                + ") thì KHÔNG xử lý thêm. Nếu khách chuyển thêm lần nữa thì Cộng ví tại tab Đối soát.");
                return PaymentWebhookFacade.WebhookResult.SUCCESS;
            }

            if ("PENDING".equals(status)) {
                if (amount.compareTo(totalAmount) < 0) {
                    if (customerTelegramId == null) {
                        // Tiền CHƯA áp vào đơn: hủy đơn + nhả kho. Không đẩy đơn sang PAID_REVIEW_REQUIRED
                        // vì trạng thái đó cho hoàn totalAmount, lớn hơn số tiền khách thực chuyển.
                        cancellationService.releaseOnlyReservedAccounts(order);
                        order.setStatus("CANCELLED_UNDERPAID");
                        appendAdminNote(order, String.format(
                                "Khách chuyển %,dđ (Tổng đơn %,dđ) nhưng không tìm thấy thông tin Telegram để hoàn ví. Đơn đã hủy, yêu cầu Admin cộng ví thủ công từ tab Đối soát.",
                                amount.longValue(), totalAmount.longValue()));
                        orderRepository.save(order);
                        event.setStatus("REVIEW_REQUIRED");
                        event.setErrorCode("CUSTOMER_NOT_FOUND");
                        event.setReferenceCode(matchedCode);
                        webhookEventRepository.save(event);

                        notificationService.createNotification(
                                "Giao dịch cần đối soát",
                                "Đơn #" + matchedCode + " nhận " + String.format("%,d", amount.longValue())
                                        + "đ (Thiếu " + String.format("%,d", totalAmount.subtract(amount).longValue())
                                        + "đ) nhưng không tìm thấy khách hàng để hoàn ví. Đơn đã hủy.",
                                "ORDER",
                                matchedCode);
                        return PaymentWebhookFacade.WebhookResult.SUCCESS;
                    }
                    WalletTransaction underpaidTx = walletService.deposit(
                            customerTelegramId,
                            amount,
                            matchedCode + "_UNDERPAID",
                            "SEPAY_UNDERPAID_" + cleanTxId);
                    cancellationService.releaseOnlyReservedAccounts(order);

                    BigDecimal missingAmount = totalAmount.subtract(amount);
                    appendAdminNote(order, String.format(
                            "Khách thanh toán thiếu: Đơn hàng %,dđ nhưng chỉ chuyển %,dđ (Thiếu %,dđ). Hệ thống đã tự động hoàn %,dđ vào số dư ví của khách (Mã GD ví: %s).",
                            totalAmount.longValue(), amount.longValue(), missingAmount.longValue(), amount.longValue(),
                            "SEPAY_UNDERPAID_" + cleanTxId));
                    order.setStatus("CANCELLED_UNDERPAID");
                    orderRepository.save(order);

                    event.setStatus("UNDERPAID_TO_WALLET");
                    event.setReferenceCode(matchedCode);
                    webhookEventRepository.save(event);
                    // xóa order message

                    Integer qrMessageId = order.getTelegramMessageId();
                    afterCommit(() -> {
                        if (qrMessageId != null) {
                            messageSender.deleteMessage(null, customerTelegramId, qrMessageId);
                        }
                        // gửi thông báo cho khách hàng
                        sendUnderpaidTelegramNotification(customerTelegramId, matchedCode, totalAmount, amount,
                                underpaidTx);
                    });

                    String usernameDisplay = order.getCustomerUsername() != null ? "@" + order.getCustomerUsername()
                            : "ID: " + customerTelegramId;
                    notificationService.createNotification(
                            "Đơn hàng thiếu tiền",
                            "Đơn #" + matchedCode + " của " + usernameDisplay + " bị hủy do chuyển thiếu ("
                                    + String.format("%,d", amount.longValue()) + "đ / "
                                    + String.format("%,d", totalAmount.longValue())
                                    + "đ). Đã tự động hoàn tiền vào ví.",
                            "ORDER",
                            matchedCode);
                    return PaymentWebhookFacade.WebhookResult.SUCCESS;
                }

                OrderService.ConfirmPaymentResult confirmResult = orderService.confirmPayment(matchedCode);
                Integer qrMessageId = order.getTelegramMessageId();
                if (customerTelegramId != null && qrMessageId != null) {
                    afterCommit(() -> messageSender.deleteMessage(null, customerTelegramId, qrMessageId));
                }
                event.setReferenceCode(matchedCode);
                switch (confirmResult) {
                    case DELIVERY_PENDING, SUPPLIER_PENDING, MANUAL_PENDING -> {
                        event.setStatus("PAYMENT_APPLIED");
                        if (walletTelegramNotifier != null) {
                            walletTelegramNotifier.notifyBankOrderPaymentAfterCommit(order, totalAmount, cleanTxId, false);
                        }
                    }
                    case REVIEW_REQUIRED -> {
                        // Tiền ĐÃ áp vào đơn (PAID_REVIEW_REQUIRED / DELIVERY_REVIEW_REQUIRED). Không để event ở trạng thái
                        // resolvable: Cộng ví từ event + Hoàn tiền đơn = trả 2 lần. Đồng bộ với PaymentEventResolutionService.linkOrder.
                        event.setStatus("PAYMENT_APPLIED_REVIEW_REQUIRED");
                        event.setErrorCode("ORDER_DELIVERY_REVIEW_REQUIRED");
                    }
                    case ALREADY_PROCESSED -> {
                        event.setStatus("REVIEW_REQUIRED");
                        event.setErrorCode("ORDER_ALREADY_PROCESSED");
                    }
                }
                webhookEventRepository.save(event);
                if (confirmResult == OrderService.ConfirmPaymentResult.REVIEW_REQUIRED) {
                    notifyReviewRequired(event, "đơn " + matchedCode + " đã nhận tiền nhưng cần kiểm tra giao hàng",
                            "Tiền đã áp vào đơn: xử lý tại tab Đơn hàng (giao tay hoặc Hoàn tiền). KHÔNG cộng ví từ giao dịch này.");
                } else if (confirmResult == OrderService.ConfirmPaymentResult.ALREADY_PROCESSED) {
                    notifyReviewRequired(event, "đơn " + matchedCode + " đã được xử lý trước đó");
                }

                if (amount.compareTo(totalAmount) > 0 && customerTelegramId != null) {
                    BigDecimal surplus = amount.subtract(totalAmount);
                    WalletTransaction surplusTx = walletService.deposit(
                            customerTelegramId,
                            surplus,
                            matchedCode + "_SURPLUS",
                            "SEPAY_SURPLUS_" + cleanTxId);

                    boolean paymentApplied = confirmResult == OrderService.ConfirmPaymentResult.DELIVERY_PENDING
                            || confirmResult == OrderService.ConfirmPaymentResult.SUPPLIER_PENDING
                            || confirmResult == OrderService.ConfirmPaymentResult.MANUAL_PENDING;
                    String resultDescription = paymentApplied
                            ? "Thanh toán đơn đã được ghi nhận"
                            : "Thanh toán đơn đang chờ Admin kiểm tra";

                    appendAdminNote(order, String.format(
                            "Khách chuyển thừa %,dđ (Đơn %,dđ, chuyển %,dđ). %s và hệ thống đã tự động cộng %,dđ tiền thừa vào ví khách.",
                            surplus.longValue(), totalAmount.longValue(), amount.longValue(), resultDescription,
                            surplus.longValue()));
                    orderRepository.save(order);

                    String usernameDisplay = order.getCustomerUsername() != null ? "@" + order.getCustomerUsername()
                            : "ID: " + customerTelegramId;
                    notificationService.createNotification(
                            "Đơn hàng chuyển thừa tiền",
                            "Đơn #" + matchedCode + " của " + usernameDisplay + " chuyển thừa "
                                    + String.format("%,d", surplus.longValue()) + "đ (" + resultDescription
                                    + "). Đã cộng tiền thừa vào ví.",
                            "ORDER",
                            matchedCode);

                    afterCommit(() -> sendSurplusTelegramNotification(customerTelegramId, matchedCode, surplus, surplusTx));
                } else if (amount.compareTo(totalAmount) > 0) {
                    BigDecimal surplus = amount.subtract(totalAmount);
                    appendAdminNote(order, String.format(
                            "Khách chuyển thừa %,dđ nhưng không tìm thấy thông tin Telegram để cộng phần tiền thừa vào ví. Yêu cầu Admin đối soát.",
                            surplus.longValue()));
                    orderRepository.save(order);
                    // Phần tổng đơn đã áp vào đơn: khi đối soát chỉ được cộng phần thừa
                    event.setStatus("SURPLUS_REVIEW_REQUIRED");
                    event.setErrorCode("CUSTOMER_NOT_FOUND_FOR_SURPLUS");
                    webhookEventRepository.save(event);

                    notificationService.createNotification(
                            "Giao dịch cần đối soát",
                            "Đơn #" + matchedCode + " chuyển thừa " + String.format("%,d", surplus.longValue())
                                    + "đ nhưng không tìm thấy thông tin khách hàng để cộng vào ví.",
                            "ORDER",
                            matchedCode);
                }
            } else if ("DELIVERY_PENDING".equals(status) || "SUPPLIER_PENDING".equals(status)
                    || "SUPPLIER_REVIEW_REQUIRED".equals(status) || "COMPLETED".equals(status)
                    || "CANCELLED".equals(status) || "EXPIRED".equals(status) || "CANCELLED_UNDERPAID".equals(status)) {
                if (customerTelegramId != null) {
                    WalletTransaction extraTx = walletService.deposit(
                            customerTelegramId,
                            amount,
                            matchedCode + "_EXTRA",
                            "SEPAY_EXTRA_" + cleanTxId);
                    String statusVietnamese = getStatusLabel(status);
                    appendAdminNote(order, String.format(
                            "Khách chuyển tiền khi đơn %s: Nhận %,dđ. Đã tự động cộng vào số dư ví của khách.",
                            statusVietnamese, amount.longValue()));
                    orderRepository.save(order);
                    event.setStatus("EXTRA_PAID_TO_WALLET");

                    String usernameDisplay = order.getCustomerUsername() != null ? "@" + order.getCustomerUsername()
                            : "ID: " + customerTelegramId;
                    notificationService.createNotification(
                            "Thanh toán đơn " + statusVietnamese,
                            "Khách " + usernameDisplay + " vừa chuyển " + String.format("%,d", amount.longValue())
                                    + "đ vào đơn #" + matchedCode + " (" + statusVietnamese
                                    + "). Tiền đã được tự động cộng vào ví.",
                            "ORDER",
                            matchedCode);

                    afterCommit(() -> sendExtraPaymentTelegramNotification(customerTelegramId, matchedCode, amount, statusVietnamese, extraTx));
                } else {
                    String statusVietnamese = getStatusLabel(status);
                    appendAdminNote(order, String.format(
                            "Đơn %s nhận %,dđ nhưng không tìm thấy thông tin Telegram để cộng tiền vào ví. Yêu cầu Admin đối soát.",
                            statusVietnamese,
                            amount.longValue()));
                    orderRepository.save(order);
                    event.setStatus("REVIEW_REQUIRED");
                    event.setErrorCode("CUSTOMER_NOT_FOUND");
                    webhookEventRepository.save(event);

                    notificationService.createNotification(
                            "Giao dịch cần đối soát",
                            "Đơn #" + matchedCode + " nhận " + String.format("%,d", amount.longValue())
                                    + "đ (đơn ở trạng thái " + statusVietnamese
                                    + ") nhưng không tìm thấy khách hàng để cộng vào ví.",
                            "ORDER",
                            matchedCode);
                }
                event.setReferenceCode(matchedCode);
                webhookEventRepository.save(event);
            } else {
                // Tiền CHƯA áp vào đơn (đơn đã ở trạng thái khác PENDING) -> Admin được cộng ví toàn bộ
                event.setStatus("REVIEW_REQUIRED");
                event.setErrorCode("ORDER_NOT_PAYABLE_STATE");
                event.setReferenceCode(matchedCode);
                webhookEventRepository.save(event);
                notifyReviewRequired(event, "đơn " + matchedCode + " đang ở trạng thái " + getStatusLabel(status)
                        + " nhưng vẫn nhận thêm tiền");
            }
        }

        return PaymentWebhookFacade.WebhookResult.SUCCESS;
    }

    // Mọi giao dịch rơi vào REVIEW_REQUIRED/UNMATCHED đều phải báo Admin, tránh tiền khách nằm im không ai xử lý
    private void notifyReviewRequired(PaymentWebhookEvent event, String reason) {
        notifyReviewRequired(event, reason, DEFAULT_REVIEW_HINT);
    }

    private void notifyReviewRequired(PaymentWebhookEvent event, String reason, String actionHint) {
        String rawContent = event.getRawContent() != null ? event.getRawContent() : "";
        if (rawContent.length() > 120) {
            rawContent = rawContent.substring(0, 120) + "...";
        }
        notificationService.createNotification(
                "Giao dịch cần đối soát",
                String.format("Nhận %,dđ (GD %s) — %s. Nội dung CK: \"%s\". %s",
                        event.getAmount() != null ? event.getAmount().longValue() : 0L,
                        event.getProviderTransactionId(),
                        reason,
                        rawContent,
                        actionHint),
                "PAYMENT_REVIEW",
                event.getProviderTransactionId());
        if (adminOrderTelegramNotifier != null) {
            adminOrderTelegramNotifier.notifyPaymentReviewAfterCommit(
                    event.getAmount(),
                    event.getProviderTransactionId(),
                    rawContent,
                    reason,
                    actionHint
            );
        }
    }

    // Gọi Telegram sau khi commit: không giữ lock đơn + connection (pool Hikari chỉ 5) trong lúc chờ mạng,
    // và không báo khách "đã cộng tiền" khi transaction còn có thể rollback.
    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runQuietly(action);
                }
            });
        } else {
            runQuietly(action); // unit test không có transaction
        }
    }

    // Exception ném từ afterCommit sẽ lan ra caller (webhook trả 500) và bỏ qua các synchronization phía sau
    // (khách mất thông báo). Tiền không bị cộng lặp nhờ uk_provider_event, nhưng vẫn phải chặn tại đây.
    // Chỉ bắt RuntimeException: không nuốt Error (OOM, StackOverflow).
    private void runQuietly(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ex) {
            log.error("Tác vụ Telegram sau commit thất bại: {}", ex.getMessage(), ex);
        }
    }

    // Checkout luôn set cả hai, nhưng các chỗ khác (OrderService) đều fallback sang customer -> đồng bộ lại
    private Long resolveCustomerTelegramId(OrderTable order) {
        if (order.getCustomerTelegramId() != null) {
            return order.getCustomerTelegramId();
        }
        return order.getCustomer() != null ? order.getCustomer().getTelegramId() : null;
    }

    private void appendAdminNote(OrderTable order, String rawNote) {
        String formattedNote = "[THANH TOÁN TỰ ĐỘNG] " + rawNote;
        String existing = order.getAdminNote();
        order.setAdminNote(
                existing == null || existing.isBlank()
                        ? formattedNote
                        : existing + "\n\n" + formattedNote);
    }

    private String getStatusLabel(String status) {
        return OrderStatusLabels.label(status);
    }

    private void sendDepositSuccessTelegramNotification(Long customerTelegramId,
            String depositCode,
            BigDecimal amount,
            WalletTransaction depositTx) {
        if (customerTelegramId == null || messageSender == null) {
            return;
        }
        try {
            BigDecimal currentBalance = (depositTx != null && depositTx.getBalanceAfter() != null)
                    ? depositTx.getBalanceAfter()
                    : walletService.getBalance(customerTelegramId);

            String message = String.format(
                    "🎉 **NẠP TIỀN VÀO VÍ THÀNH CÔNG!**\n\n"
                            + "• **Mã giao dịch:** `%s`\n"
                            + "• **Số tiền nạp:** +%,d đ\n"
                            + "💰 **Số dư ví hiện tại:** %,d đ\n\n"
                            + "✨ _Cảm ơn bạn đã sử dụng dịch vụ! Bạn có thể dùng số dư ví để mua hàng bất kỳ lúc nào._",
                    depositCode,
                    amount.longValue(),
                    currentBalance.longValue());
            messageSender.sendMessageToUser(customerTelegramId, message);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo nạp tiền cho customer {}: {}", customerTelegramId,
                    ex.getMessage());
        }
    }

    private void sendUnderpaidTelegramNotification(Long customerTelegramId,
            String orderCode,
            BigDecimal totalAmount,
            BigDecimal receivedAmount,
            WalletTransaction underpaidTx) {
        if (customerTelegramId == null || messageSender == null) {
            return;
        }
        try {
            BigDecimal missingAmount = totalAmount.subtract(receivedAmount);
            BigDecimal currentBalance = (underpaidTx != null && underpaidTx.getBalanceAfter() != null)
                    ? underpaidTx.getBalanceAfter()
                    : walletService.getBalance(customerTelegramId);

            String message = String.format(
                    "⚠️ **ĐƠN HÀNG ĐÃ BỊ HỦY DO THANH TOÁN THIẾU TIỀN!**\n\n"
                            + "• **Mã đơn hàng:** `%s`\n"
                            + "• **Giá trị đơn hàng:** %,d đ\n"
                            + "• **Số tiền nhận được:** %,d đ (Thiếu: %,d đ)\n\n"
                            + "👉 Số tiền **%,d đ** đã được tự động cộng vào **Ví Bot** của bạn.\n"
                            + "💰 **Số dư ví hiện tại:** %,d đ\n\n"
                            + "_Bạn có thể nạp thêm cho đủ hoặc sử dụng số dư ví để đặt lại đơn hàng mới!_",
                    orderCode,
                    totalAmount.longValue(),
                    receivedAmount.longValue(),
                    missingAmount.longValue(),
                    receivedAmount.longValue(),
                    currentBalance.longValue());
            messageSender.sendMessageToUser(customerTelegramId, message);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo Underpaid cho customer {}: {}", customerTelegramId,
                    ex.getMessage());
        }
    }

    private void sendExtraPaymentTelegramNotification(Long customerTelegramId,
            String orderCode,
            BigDecimal amount,
            String statusVietnamese,
            WalletTransaction extraTx) {
        if (customerTelegramId == null || messageSender == null) {
            return;
        }
        try {
            BigDecimal currentBalance = (extraTx != null && extraTx.getBalanceAfter() != null)
                    ? extraTx.getBalanceAfter()
                    : walletService.getBalance(customerTelegramId);

            String message = String.format(
                    "💰 **TIỀN ĐÃ ĐƯỢC CỘNG VÀO VÍ BOT!**\n\n"
                            + "• **Mã đơn hàng:** `%s` (%s)\n"
                            + "• **Số tiền nhận:** +%,d đ\n\n"
                            + "👉 Do đơn hàng này %s, số tiền bạn vừa chuyển đã được hệ thống tự động cộng trực tiếp vào **Ví Bot** của bạn.\n"
                            + "💵 **Số dư ví hiện tại:** %,d đ\n\n"
                            + "_Bạn có thể sử dụng số dư ví để đặt mua sản phẩm mới bất kỳ lúc nào!_",
                    orderCode,
                    statusVietnamese,
                    amount.longValue(),
                    statusVietnamese,
                    currentBalance.longValue());
            messageSender.sendMessageToUser(customerTelegramId, message);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo Extra Payment cho customer {}: {}", customerTelegramId,
                    ex.getMessage());
        }
    }

    private void sendSurplusTelegramNotification(Long customerTelegramId,
            String orderCode,
            BigDecimal surplus,
            WalletTransaction surplusTx) {
        if (customerTelegramId == null || messageSender == null) {
            return;
        }
        try {
            BigDecimal currentBalance = (surplusTx != null && surplusTx.getBalanceAfter() != null)
                    ? surplusTx.getBalanceAfter()
                    : walletService.getBalance(customerTelegramId);

            String message = String.format(
                    "💵 **TIỀN THỪA ĐÃ ĐƯỢC CỘNG VÀO VÍ BOT!**\n\n"
                            + "• **Mã đơn hàng:** `%s`\n"
                            + "• **Số tiền chuyển thừa:** +%,d đ\n\n"
                            + "👉 Số tiền thừa đã được tự động cộng vào **Ví Bot** của bạn.\n"
                            + "💰 **Số dư ví hiện tại:** %,d đ\n\n"
                            + "_Bạn có thể sử dụng số dư ví để mua hàng bất kỳ lúc nào!_",
                    orderCode,
                    surplus.longValue(),
                    currentBalance.longValue());
            messageSender.sendMessageToUser(customerTelegramId, message);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo tiền thừa cho customer {}: {}", customerTelegramId,
                    ex.getMessage());
        }
    }
}
