package com.botshop.payment.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotShopTelegramBot;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.order.service.OrderService;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.repository.WalletTransactionRepository;
import com.botshop.wallet.service.WalletService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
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
    private final BotShopTelegramBot bot;
    private final com.botshop.notification.service.NotificationService notificationService;

    private static final Pattern PAYMENT_CODE_PATTERN =
            Pattern.compile("(?<![A-Z0-9])(NAP|ORD)_?([A-F0-9]{8})(?![A-Z0-9])");

    public PaymentWebhookProcessor(PaymentWebhookEventRepository webhookEventRepository,
                                   WalletService walletService,
                                   WalletTransactionRepository walletTransactionRepository,
                                   OrderService orderService,
                                   OrderRepository orderRepository,
                                   OrderCancellationService cancellationService,
                                   BotMessageSender messageSender,
                                   @Lazy BotShopTelegramBot bot,
                                   com.botshop.notification.service.NotificationService notificationService) {
        this.webhookEventRepository = webhookEventRepository;
        this.walletService = walletService;
        this.walletTransactionRepository = walletTransactionRepository;
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.cancellationService = cancellationService;
        this.messageSender = messageSender;
        this.bot = bot;
        this.notificationService = notificationService;
    }

    @Transactional
    public PaymentWebhookFacade.WebhookResult processWebhookInTransaction(BigDecimal amount, String content, String transactionId) {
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

                WalletTransaction depositTx = walletService.deposit(customerTelegramId, amount, matchedCode, "SEPAY_DEP_" + cleanTxId);
                event.setStatus("COMPLETED");
                event.setReferenceCode(matchedCode);
                webhookEventRepository.save(event);

                // 1. Tạo thông báo cho Admin trên Web (bắn SSE real-time)
                String usernameDisplay = customerUsername != null ? "@" + customerUsername : "ID: " + customerTelegramId;
                notificationService.createNotification(
                        "Nạp tiền thành công",
                        "Khách hàng " + usernameDisplay + " vừa nạp thành công " + String.format("%,d", amount.longValue()) + "đ vào ví.",
                        "DEPOSIT",
                        matchedCode
                );

                // 2. Gửi tin nhắn Telegram cho khách hàng
                sendDepositSuccessTelegramNotification(customerTelegramId, matchedCode, amount, depositTx);
            } else {
                event.setStatus("REVIEW_REQUIRED");
                event.setErrorCode("DEPOSIT_REQUEST_NOT_FOUND");
                webhookEventRepository.save(event);
            }
            return PaymentWebhookFacade.WebhookResult.SUCCESS;
        }

        if (matchedCode.startsWith("ORD_")) {
            OrderTable order = orderRepository.findByOrderCodeForUpdate(matchedCode).orElse(null);
            if (order == null) {
                event.setStatus("UNMATCHED");
                event.setErrorCode("ORDER_NOT_FOUND");
                webhookEventRepository.save(event);
                return PaymentWebhookFacade.WebhookResult.SUCCESS;
            }

            BigDecimal totalAmount = order.getTotalAmount();
            String status = order.getStatus();

            if ("PENDING".equals(status)) {
                if (amount.compareTo(totalAmount) < 0) {
                    if (order.getCustomerTelegramId() == null) {
                        order.setStatus("PAID_REVIEW_REQUIRED");
                        orderRepository.save(order);
                        event.setStatus("REVIEW_REQUIRED");
                        event.setErrorCode("CUSTOMER_NOT_FOUND");
                        webhookEventRepository.save(event);
                        return PaymentWebhookFacade.WebhookResult.SUCCESS;
                    }
                    WalletTransaction underpaidTx = walletService.deposit(
                            order.getCustomerTelegramId(),
                            amount,
                            matchedCode + "_UNDERPAID",
                            "SEPAY_UNDERPAID_" + cleanTxId
                    );
                    cancellationService.releaseOnlyReservedAccounts(order);
                    order.setStatus("CANCELLED_UNDERPAID");
                    orderRepository.save(order);
                    event.setStatus("UNDERPAID_TO_WALLET");
                    event.setReferenceCode(matchedCode);
                    webhookEventRepository.save(event);

                    sendUnderpaidTelegramNotification(order.getCustomerTelegramId(), matchedCode, totalAmount, amount, underpaidTx);
                    return PaymentWebhookFacade.WebhookResult.SUCCESS;
                }

                OrderService.ConfirmPaymentResult confirmResult = orderService.confirmPayment(matchedCode);
                switch (confirmResult) {
                    case DELIVERY_PENDING, MANUAL_PENDING -> event.setStatus("PAYMENT_APPLIED");
                    case REVIEW_REQUIRED, ALREADY_PROCESSED -> event.setStatus("REVIEW_REQUIRED");
                }
                event.setReferenceCode(matchedCode);
                webhookEventRepository.save(event);

                if (amount.compareTo(totalAmount) > 0 && order.getCustomerTelegramId() != null) {
                    BigDecimal surplus = amount.subtract(totalAmount);
                    walletService.deposit(
                            order.getCustomerTelegramId(),
                            surplus,
                            matchedCode + "_SURPLUS",
                            "SEPAY_SURPLUS_" + cleanTxId
                    );
                }
            } else if ("DELIVERY_PENDING".equals(status) || "COMPLETED".equals(status) || "CANCELLED".equals(status) || "EXPIRED".equals(status)) {
                if (order.getCustomerTelegramId() != null) {
                    walletService.deposit(
                            order.getCustomerTelegramId(),
                            amount,
                            matchedCode + "_EXTRA",
                            "SEPAY_EXTRA_" + cleanTxId
                    );
                    event.setStatus("EXTRA_PAID_TO_WALLET");
                } else {
                    event.setStatus("REVIEW_REQUIRED");
                    event.setErrorCode("CUSTOMER_NOT_FOUND");
                }
                event.setReferenceCode(matchedCode);
                webhookEventRepository.save(event);
            } else {
                event.setStatus("REVIEW_REQUIRED");
                event.setReferenceCode(matchedCode);
                webhookEventRepository.save(event);
            }
        }

        return PaymentWebhookFacade.WebhookResult.SUCCESS;
    }

    private void sendDepositSuccessTelegramNotification(Long customerTelegramId,
                                                        String depositCode,
                                                        BigDecimal amount,
                                                        WalletTransaction depositTx) {
        if (customerTelegramId == null || bot == null || messageSender == null) {
            return;
        }
        try {
            BigDecimal currentBalance = (depositTx != null && depositTx.getBalanceAfter() != null)
                    ? depositTx.getBalanceAfter()
                    : walletService.getBalance(customerTelegramId);

            String message = String.format(
                    "🎉 <b>NẠP TIỀN VÀO VÍ THÀNH CÔNG!</b>\n\n"
                            + "• <b>Mã giao dịch:</b> <code>%s</code>\n"
                            + "• <b>Số tiền nạp:</b> +%,d đ\n"
                            + "💰 <b>Số dư ví hiện tại:</b> %,d đ\n\n"
                            + "<i>Cảm ơn bạn đã sử dụng dịch vụ! Bạn có thể dùng số dư ví để mua hàng bất kỳ lúc nào.</i>",
                    depositCode,
                    amount.longValue(),
                    currentBalance.longValue()
            );
            messageSender.sendMessageToUser(bot, customerTelegramId, message);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo nạp tiền cho customer {}: {}", customerTelegramId, ex.getMessage());
        }
    }

    private void sendUnderpaidTelegramNotification(Long customerTelegramId,
                                                   String orderCode,
                                                   BigDecimal totalAmount,
                                                   BigDecimal receivedAmount,
                                                   WalletTransaction underpaidTx) {
        if (customerTelegramId == null || bot == null || messageSender == null) {
            return;
        }
        try {
            BigDecimal missingAmount = totalAmount.subtract(receivedAmount);
            BigDecimal currentBalance = (underpaidTx != null && underpaidTx.getBalanceAfter() != null)
                    ? underpaidTx.getBalanceAfter()
                    : walletService.getBalance(customerTelegramId);

            String message = String.format(
                    "⚠️ <b>ĐƠN HÀNG ĐÃ BỊ HỦY DO THANH TOÁN THIẾU TIỀN!</b>\n\n"
                            + "• <b>Mã đơn hàng:</b> <code>%s</code>\n"
                            + "• <b>Giá trị đơn hàng:</b> %,d đ\n"
                            + "• <b>Số tiền nhận được:</b> %,d đ (Thiếu: %,d đ)\n\n"
                            + "👉 Số tiền <b>%,d đ</b> đã được tự động cộng vào <b>Ví Bot</b> của bạn.\n"
                            + "💰 <b>Số dư ví hiện tại:</b> %,d đ\n\n"
                            + "<i>Bạn có thể nạp thêm cho đủ hoặc sử dụng số dư ví để đặt lại đơn hàng mới!</i>",
                    orderCode,
                    totalAmount.longValue(),
                    receivedAmount.longValue(),
                    missingAmount.longValue(),
                    receivedAmount.longValue(),
                    currentBalance.longValue()
            );
            messageSender.sendMessageToUser(bot, customerTelegramId, message);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo Underpaid cho customer {}: {}", customerTelegramId, ex.getMessage());
        }
    }
}
