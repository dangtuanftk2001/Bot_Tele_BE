package com.botshop.payment.service;

import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final PaymentConfigRepository paymentConfigRepository;
    private final PaymentWebhookFacade webhookFacade;

    public PaymentConfig getDefaultPaymentConfig() {
        return paymentConfigRepository.findByIsDefaultTrue().orElse(null);
    }

    public void processWebhook(BigDecimal amount, String content) {
        if (content == null || content.trim().isEmpty() || amount == null || amount.signum() <= 0) {
            return;
        }
        String syntheticId = "LEGACY_" + UUID.randomUUID().toString().substring(0, 8);
        webhookFacade.handleWebhook(amount, content, syntheticId);
    }
}
