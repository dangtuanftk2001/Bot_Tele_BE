package com.botshop.payment.controller;

import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.payment.service.PaymentEventResolutionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/payment-events")
@PreAuthorize("hasAuthority('ADMIN') or hasRole('ADMIN')")
@RequiredArgsConstructor
public class PaymentWebhookEventController {

    private final PaymentWebhookEventRepository eventRepository;
    private final PaymentEventResolutionService resolutionService;

    @GetMapping
    public ResponseEntity<List<PaymentWebhookEvent>> getEvents(@RequestParam(value = "status", required = false) String status) {
        if (status != null && !status.trim().isEmpty()) {
            return ResponseEntity.ok(eventRepository.findAll().stream().filter(e -> status.equalsIgnoreCase(e.getStatus())).toList());
        }
        return ResponseEntity.ok(eventRepository.findAll());
    }

    @PostMapping("/{id}/credit-wallet")
    public ResponseEntity<?> creditWallet(@PathVariable Long id, @RequestBody Map<String, Object> body, Authentication auth) {
        Long telegramId = Long.valueOf(body.get("telegramId").toString());
        String note = body.getOrDefault("note", "Thủ công cộng ví bởi Admin").toString();
        String adminUsername = auth != null ? auth.getName() : "ADMIN";

        PaymentWebhookEvent resolved = resolutionService.creditWallet(id, telegramId, note, adminUsername);
        return ResponseEntity.ok(resolved);
    }

    @PostMapping("/{id}/link-order")
    public ResponseEntity<?> linkOrder(@PathVariable Long id, @RequestBody Map<String, Object> body, Authentication auth) {
        String orderCode = body.get("orderCode").toString();
        String note = body.getOrDefault("note", "Ghép đơn thủ công bởi Admin: " + orderCode).toString();
        String adminUsername = auth != null ? auth.getName() : "ADMIN";

        PaymentWebhookEvent resolved = resolutionService.linkOrder(id, orderCode, note, adminUsername);
        return ResponseEntity.ok(resolved);
    }
}
