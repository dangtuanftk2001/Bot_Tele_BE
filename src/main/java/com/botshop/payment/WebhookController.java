package com.botshop.payment;

import com.botshop.payment.dto.SepayWebhookRequest;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.service.PaymentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/webhook")
public class WebhookController {

    private final PaymentService paymentService;

    public WebhookController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping("/sepay")
    public ResponseEntity<String> handleSepayWebhook(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody SepayWebhookRequest request) {

        PaymentConfig config = paymentService.getDefaultPaymentConfig();
        if (config == null || !"SEPAY".equalsIgnoreCase(config.getWebhookProvider())) {
            return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).body("Webhook provider not configured");
        }

        if (config.getWebhookApiKey() != null && !config.getWebhookApiKey().isEmpty()) {
            String expectedAuth = "Apikey " + config.getWebhookApiKey();
            if (authHeader == null || !authHeader.equals(expectedAuth)) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid API Key");
            }
        }

        if ("in".equalsIgnoreCase(request.getTransferType())) {
            paymentService.processWebhook(request.getTransferAmount(), request.getContent());
        }

        return ResponseEntity.ok()
                .header("Content-Type", "application/json")
                .body("{\"success\": true}");
    }
}
