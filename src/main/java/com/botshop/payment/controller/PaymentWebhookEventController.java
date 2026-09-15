package com.botshop.payment.controller;

import com.botshop.common.security.StepUpAuthService;
import com.botshop.payment.dto.CreditWalletFromEventRequest;
import com.botshop.payment.dto.LinkOrderFromEventRequest;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.payment.service.PaymentEventResolutionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/payment-events")
@PreAuthorize("hasAnyAuthority('ADMIN', 'STAFF')")
@RequiredArgsConstructor
public class PaymentWebhookEventController {

    private final PaymentWebhookEventRepository eventRepository;
    private final PaymentEventResolutionService resolutionService;
    private final StepUpAuthService stepUpAuthService;

    @GetMapping
    public ResponseEntity<List<PaymentWebhookEvent>> getEvents(@RequestParam(value = "status", required = false) String status) {
        if (status != null && !status.trim().isEmpty()) {
            return ResponseEntity.ok(eventRepository.findAll().stream().filter(e -> status.equalsIgnoreCase(e.getStatus())).toList());
        }
        return ResponseEntity.ok(eventRepository.findAll());
    }

    // Cộng tiền vào ví bất kỳ = chuyển tiền: chỉ ADMIN + nhập lại mật khẩu (đồng bộ với adjust-wallet)
    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/{id}/credit-wallet")
    public ResponseEntity<?> creditWallet(@PathVariable Long id,
                                          @Valid @RequestBody CreditWalletFromEventRequest request,
                                          Authentication auth) {
        String adminUsername = auth.getName();
        stepUpAuthService.verifyAdmin(adminUsername, request.getAdminPassword(), "PAYMENT_EVENT_CREDIT_WALLET");
        String note = request.getNote() != null ? request.getNote() : "Thủ công cộng ví bởi Admin";

        PaymentWebhookEvent resolved = resolutionService.creditWallet(id, request.getTelegramId(), note, adminUsername);
        return ResponseEntity.ok(resolved);
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/{id}/link-order")
    public ResponseEntity<?> linkOrder(@PathVariable Long id,
                                       @Valid @RequestBody LinkOrderFromEventRequest request,
                                       Authentication auth) {
        String adminUsername = auth.getName();
        stepUpAuthService.verifyAdmin(adminUsername, request.getAdminPassword(), "PAYMENT_EVENT_LINK_ORDER");
        String orderCode = request.getOrderCode().trim().toUpperCase();
        String note = request.getNote() != null ? request.getNote() : "Ghép đơn thủ công bởi Admin: " + orderCode;

        PaymentWebhookEvent resolved = resolutionService.linkOrder(id, orderCode, note, adminUsername);
        return ResponseEntity.ok(resolved);
    }
}
