package com.botshop.payment.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.order.service.OrderService;
import com.botshop.order.util.OrderStatusLabels;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.repository.WalletTransactionRepository;
import com.botshop.wallet.service.WalletService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    // Chấp nhận khách/app ngân hàng thay "_" bằng dấu cách, gạch ngang, dấu chấm hoặc bỏ hẳn (ORD 1A2B3C4D, ORD-1A2B3C4D)
    private static final Pattern PAYMENT_CODE_PATTERN = Pattern
            .compile("(?<![A-Z0-9])(NAP|ORD)[\\s_.\\-]?([A-F0-9]{8})(?![A-Z0-9])");

    public PaymentWebhookProcessor(PaymentWebhookEventRepository webhookEventRepository,
            WalletService walletService,
            WalletTransactionRepository walletTransactionRepository,
            OrderService orderService,
            OrderRepository orderRepository,
            OrderCancellationService cancellationService,
            BotMessageSender messageSender,
            com.botshop.notification.service.NotificationService notificationService) {
        this.webhookEventRepository = webhookEventRepository;
        this.walletService = walletService;
        this.walletTransactionRepository = walletTransactionRepository;
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.cancellationService = cancellationService;
        this.messageSender = messageSender;
        this.notificationService = notificationService;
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
                sendDepositSuccessTelegramNotification(customerTelegramId, matchedCode, amount, depositTx);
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

            if ("PENDING".equals(status)) {
                if (amount.compareTo(totalAmount) < 0) {
                    if (order.getCustomerTelegramId() == null) {
                        order.setStatus("PAID_REVIEW_REQUIRED");
                        appendAdminNote(order, String.format(
                                "Khách chuyển thiếu %,dđ (Tổng đơn %,dđ) nhưng không tìm thấy thông tin Telegram để hoàn ví. Yêu cầu Admin đối soát.",
                                amount.longValue(), totalAmount.longValue()));
                        orderRepository.save(order);
                        event.setStatus("REVIEW_REQUIRED");
                        event.setErrorCode("CUSTOMER_NOT_FOUND");
                        webhookEventRepository.save(event);

                        notificationService.createNotification(
                                "Giao dịch cần đối soát",
                                "Đơn #" + matchedCode + " nhận " + String.format("%,d", amount.longValue())
                                        + "đ (Thiếu " + String.format("%,d", totalAmount.subtract(amount).longValue())
                                        + "đ) nhưng không tìm thấy khách hàng để hoàn ví.",
                                "ORDER",
                                matchedCode);
                        return PaymentWebhookFacade.WebhookResult.SUCCESS;
                    }
                    WalletTransaction underpaidTx = walletService.deposit(
                            order.getCustomerTelegramId(),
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

                    if (order.getCustomerTelegramId() != null && order.getTelegramMessageId() != null) {
                        messageSender.deleteMessage(null, order.getCustomerTelegramId(), order.getTelegramMessageId());
                    }
                    // gửi thông báo cho khách hàng
                    sendUnderpaidTelegramNotification(order.getCustomerTelegramId(), matchedCode, totalAmount, amount,
                            underpaidTx);

                    String usernameDisplay = order.getCustomerUsername() != null ? "@" + order.getCustomerUsername()
                            : (order.getCustomerTelegramId() != null ? "ID: " + order.getCustomerTelegramId()
                                    : "Khách");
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
                if (order.getCustomerTelegramId() != null && order.getTelegramMessageId() != null) {
                    messageSender.deleteMessage(null, order.getCustomerTelegramId(), order.getTelegramMessageId());
                }
                switch (confirmResult) {
                    case DELIVERY_PENDING, MANUAL_PENDING -> event.setStatus("PAYMENT_APPLIED");
                    case REVIEW_REQUIRED, ALREADY_PROCESSED -> event.setStatus("REVIEW_REQUIRED");
                }
                event.setReferenceCode(matchedCode);
                webhookEventRepository.save(event);
                if ("REVIEW_REQUIRED".equals(event.getStatus())) {
                    notifyReviewRequired(event, "đơn " + matchedCode + " đã nhận tiền nhưng cần kiểm tra giao hàng");
                }

                if (amount.compareTo(totalAmount) > 0 && order.getCustomerTelegramId() != null) {
                    BigDecimal surplus = amount.subtract(totalAmount);
                    WalletTransaction surplusTx = walletService.deposit(
                            order.getCustomerTelegramId(),
                            surplus,
                            matchedCode + "_SURPLUS",
                            "SEPAY_SURPLUS_" + cleanTxId);

                    boolean paymentApplied = confirmResult == OrderService.ConfirmPaymentResult.DELIVERY_PENDING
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
                            : (order.getCustomerTelegramId() != null ? "ID: " + order.getCustomerTelegramId()
                                    : "Khách");
                    notificationService.createNotification(
                            "Đơn hàng chuyển thừa tiền",
                            "Đơn #" + matchedCode + " của " + usernameDisplay + " chuyển thừa "
                                    + String.format("%,d", surplus.longValue()) + "đ (" + resultDescription
                                    + "). Đã cộng tiền thừa vào ví.",
                            "ORDER",
                            matchedCode);

                    sendSurplusTelegramNotification(order.getCustomerTelegramId(), matchedCode, surplus, surplusTx);
                } else if (amount.compareTo(totalAmount) > 0) {
                    BigDecimal surplus = amount.subtract(totalAmount);
                    appendAdminNote(order, String.format(
                            "Khách chuyển thừa %,dđ nhưng không tìm thấy thông tin Telegram để cộng phần tiền thừa vào ví. Yêu cầu Admin đối soát.",
                            surplus.longValue()));
                    orderRepository.save(order);
                    event.setStatus("REVIEW_REQUIRED");
                    event.setErrorCode("CUSTOMER_NOT_FOUND_FOR_SURPLUS");
                    webhookEventRepository.save(event);

                    notificationService.createNotification(
                            "Giao dịch cần đối soát",
                            "Đơn #" + matchedCode + " chuyển thừa " + String.format("%,d", surplus.longValue())
                                    + "đ nhưng không tìm thấy thông tin khách hàng để cộng vào ví.",
                            "ORDER",
                            matchedCode);
                }
            } else if ("DELIVERY_PENDING".equals(status) || "COMPLETED".equals(status) || "CANCELLED".equals(status)
                    || "EXPIRED".equals(status) || "CANCELLED_UNDERPAID".equals(status)) {
                if (order.getCustomerTelegramId() != null) {
                    WalletTransaction extraTx = walletService.deposit(
                            order.getCustomerTelegramId(),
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
                            : (order.getCustomerTelegramId() != null ? "ID: " + order.getCustomerTelegramId()
                                    : "Khách");
                    notificationService.createNotification(
                            "Thanh toán đơn " + statusVietnamese,
                            "Khách " + usernameDisplay + " vừa chuyển " + String.format("%,d", amount.longValue())
                                    + "đ vào đơn #" + matchedCode + " (" + statusVietnamese
                                    + "). Tiền đã được tự động cộng vào ví.",
                            "ORDER",
                            matchedCode);

                    sendExtraPaymentTelegramNotification(order.getCustomerTelegramId(), matchedCode, amount, statusVietnamese, extraTx);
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
                event.setStatus("REVIEW_REQUIRED");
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
        String rawContent = event.getRawContent() != null ? event.getRawContent() : "";
        if (rawContent.length() > 120) {
            rawContent = rawContent.substring(0, 120) + "...";
        }
        notificationService.createNotification(
                "Giao dịch cần đối soát",
                String.format("Nhận %,dđ (GD %s) — %s. Nội dung CK: \"%s\". Vào tab Đối soát thanh toán để Cộng ví hoặc Liên kết đơn.",
                        event.getAmount() != null ? event.getAmount().longValue() : 0L,
                        event.getProviderTransactionId(),
                        reason,
                        rawContent),
                "PAYMENT_REVIEW",
                event.getProviderTransactionId());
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
