package com.botshop.payment.service;

import com.botshop.payment.repository.PaymentWebhookEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentWebhookFacade {

    public enum WebhookResult {
        SUCCESS,
        DUPLICATE,
        FAILED
    }

    private final PaymentWebhookProcessor processor;
    private final PaymentWebhookEventRepository eventRepository;

    // Không đặt @Transactional ở đây
    public WebhookResult handleWebhook(BigDecimal amount, String content, String transactionId) {
        try {
            return processor.processWebhookInTransaction(amount, content, transactionId);
        } catch (DataIntegrityViolationException ex) {
            // Transaction của processor đã rollback xong
            boolean duplicate = eventRepository.existsByProviderAndProviderTransactionId("SEPAY", transactionId);
            if (duplicate) {
                log.info("SePay webhook duplicate detected safely via Facade: transactionId={}", transactionId);
                return WebhookResult.DUPLICATE;
            }
            log.error("Real database integrity error during webhook processing: {}", ex.getMessage(), ex);
            throw ex;
        }
    }
}
