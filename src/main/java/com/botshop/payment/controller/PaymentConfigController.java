package com.botshop.payment.controller;

import com.botshop.payment.service.PaymentConfigService;
import com.botshop.payment.entity.PaymentConfig;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

import com.botshop.payment.dto.PaymentConfigDto;

@RestController
@RequestMapping("/api/v1/admin/payment-configs")
public class PaymentConfigController {
    
    private final PaymentConfigService service;

    public PaymentConfigController(PaymentConfigService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<List<PaymentConfigDto>> getAllConfigs() {
        return ResponseEntity.ok(service.getAllConfigs());
    }

    @PostMapping
    public ResponseEntity<PaymentConfigDto> createConfig(@RequestBody PaymentConfig config) {
        return ResponseEntity.ok(service.createConfig(config));
    }
}
