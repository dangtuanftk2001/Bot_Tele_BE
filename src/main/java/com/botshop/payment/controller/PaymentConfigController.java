package com.botshop.payment.controller;

import com.botshop.payment.service.PaymentConfigService;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.dto.PaymentConfigDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import org.springframework.security.access.prepost.PreAuthorize;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/payment-configs")
@PreAuthorize("hasAuthority('ADMIN') or hasRole('ADMIN')")
public class PaymentConfigController {
    
    private final PaymentConfigService service;

    @Value("${app.base-url:}")
    private String appBaseUrl;

    @Value("${telegram.bot.webhook-url:}")
    private String telegramWebhookUrl;

    public PaymentConfigController(PaymentConfigService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<List<PaymentConfigDto>> getAllConfigs() {
        return ResponseEntity.ok(service.getAllConfigs());
    }

    @GetMapping("/webhook-info")
    public ResponseEntity<Map<String, String>> getWebhookInfo() {
        String baseUrl = "";
        
        if (appBaseUrl != null && !appBaseUrl.trim().isEmpty()) {
            baseUrl = appBaseUrl.trim();
        } else if (telegramWebhookUrl != null && !telegramWebhookUrl.trim().isEmpty()) {
            String url = telegramWebhookUrl.trim();
            if (url.contains("/api/webhook/")) {
                baseUrl = url.substring(0, url.indexOf("/api/webhook/"));
            } else {
                baseUrl = url;
            }
        }
        
        if (baseUrl.isEmpty()) {
            try {
                baseUrl = ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
            } catch (Exception e) {
                baseUrl = "http://localhost:8080";
            }
        }

        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }

        Map<String, String> info = new HashMap<>();
        info.put("baseUrl", baseUrl);
        info.put("sepayWebhookUrl", baseUrl + "/api/webhook/sepay");
        info.put("telegramWebhookUrl", baseUrl + "/api/webhook/telegram");
        return ResponseEntity.ok(info);
    }

    @PostMapping
    public ResponseEntity<PaymentConfigDto> createConfig(@RequestBody PaymentConfig config) {
        return ResponseEntity.ok(service.createConfig(config));
    }
}

