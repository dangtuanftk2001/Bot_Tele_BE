package com.botshop.payment.service;

import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.order.service.OrderService;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.repository.WalletTransactionRepository;
import com.botshop.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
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
@RequiredArgsConstructor
public class PaymentWebhookProcessor {

    private final PaymentWebhookEventRepository webhookEventRepository;
    private final WalletService walletService;
    private final WalletTransactionRepository walletTransactionRepository;
    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final OrderCancellationService cancellationService;

    private static final Pattern PAYMENT_CODE_PATTERN =
            Pattern.compile("(?<![A-Z0-9])(NAP|ORD)_([A-F0-9]{8})(?![A-Z0-9])");

    @Transactional
    public PaymentWebhookFacade.WebhookResult processWebhookInTransaction(BigDecimal amount, String content, String transactionId) {
        PaymentWebhookEvent event = PaymentWebhookEvent.builder()
                .provider("SEPAY")
                .providerTransactionId(transactionId.trim())
                .amount(amount)
                .status("PROCESSING")
                .rawContent(content)
                .build();
        event = webhookEventRepository.saveAndFlush(event);

        String upperContent = content.toUpperCase();
        Matcher matcher = PAYMENT_CODE_PATTERN.matcher(upperContent);
        List<String> codes = new ArrayList<>();
        while (matcher.find()) {
            codes.add(matcher.group());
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
                walletService.deposit(tx.getWallet().getCustomer().getTelegramId(), amount, matchedCode);
                event.setStatus("COMPLETED");
                event.setReferenceCode(matchedCode);
                webhookEventRepository.save(event);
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
                    walletService.deposit(order.getCustomerTelegramId(), amount, matchedCode + "_UNDERPAID");
                    cancellationService.releaseOnlyReservedAccounts(order);
                    order.setStatus("CANCELLED_UNDERPAID");
                    orderRepository.save(order);
                    event.setStatus("UNDERPAID_TO_WALLET");
                    event.setReferenceCode(matchedCode);
                    webhookEventRepository.save(event);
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
                    walletService.deposit(order.getCustomerTelegramId(), surplus, matchedCode + "_SURPLUS");
                }
            } else if ("DELIVERY_PENDING".equals(status) || "COMPLETED".equals(status) || "CANCELLED".equals(status) || "EXPIRED".equals(status)) {
                if (order.getCustomerTelegramId() != null) {
                    walletService.deposit(order.getCustomerTelegramId(), amount, matchedCode + "_EXTRA");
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
}
