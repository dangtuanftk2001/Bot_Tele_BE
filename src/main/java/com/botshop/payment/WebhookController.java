package com.botshop.payment;

import com.botshop.payment.dto.SepayWebhookRequest;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.service.PaymentService;
import com.botshop.payment.service.PaymentWebhookFacade;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@RestController
@RequestMapping("/api/webhook")
public class WebhookController {

    private final PaymentWebhookFacade webhookFacade;
    private final PaymentService paymentService;

    public WebhookController(PaymentWebhookFacade webhookFacade, PaymentService paymentService) {
        this.webhookFacade = webhookFacade;
        this.paymentService = paymentService;
    }

    @PostMapping("/sepay")
    public ResponseEntity<String> handleSepayWebhook(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody(required = false) SepayWebhookRequest request) {

        if (request == null || request.getId() == null || request.getTransferAmount() == null
                || request.getTransferAmount().compareTo(BigDecimal.ZERO) <= 0
                || request.getContent() == null || request.getContent().trim().isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Invalid webhook payload");
        }

        PaymentConfig config = paymentService.getDefaultPaymentConfig();
        if (config == null || !"SEPAY".equalsIgnoreCase(config.getWebhookProvider())) {
            return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).body("Webhook provider not configured");
        }

        if (config.getWebhookApiKey() == null || config.getWebhookApiKey().trim().isEmpty()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("SePay API Key is not configured on server");
        }

        // So sánh constant-time, đồng bộ với cách TelegramWebhookController kiểm tra secret token
        String expectedAuth = "Apikey " + config.getWebhookApiKey().trim();
        byte[] expected = expectedAuth.getBytes(StandardCharsets.UTF_8);
        byte[] actual = authHeader != null ? authHeader.getBytes(StandardCharsets.UTF_8) : new byte[0];
        if (authHeader == null || !MessageDigest.isEqual(expected, actual)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid API Key");
        }

        if (!"in".equalsIgnoreCase(request.getTransferType())) {
            return ResponseEntity.ok("{\"success\": true, \"message\": \"Ignored non-inbound transfer\"}");
        }

        PaymentWebhookFacade.WebhookResult result = webhookFacade.handleWebhook(
                request.getTransferAmount(),
                request.getContent(),
                String.valueOf(request.getId())
        );

        return ResponseEntity.ok()
                .header("Content-Type", "application/json")
                .body("{\"success\": true, \"result\": \"" + result.name() + "\"}");
    }
}
