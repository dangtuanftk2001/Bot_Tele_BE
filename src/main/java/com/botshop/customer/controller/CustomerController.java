package com.botshop.customer.controller;

import com.botshop.common.dto.PageResponse;
import com.botshop.customer.dto.TelegramCustomerDto;
import com.botshop.customer.service.CustomerService;
import com.botshop.order.dto.OrderListDto;
import com.botshop.wallet.dto.WalletTransactionDto;
import com.botshop.customer.dto.AdjustWalletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/customers")
@RequiredArgsConstructor
public class CustomerController {

    private final CustomerService customerService;

    @GetMapping
    public ResponseEntity<PageResponse<TelegramCustomerDto>> getCustomers(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean isDeleted,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(customerService.getCustomers(keyword, isDeleted, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<TelegramCustomerDto> getCustomerById(@PathVariable Long id) {
        return ResponseEntity.ok(customerService.getCustomerById(id));
    }

    @GetMapping("/{id}/wallet-transactions")
    public ResponseEntity<List<WalletTransactionDto>> getCustomerWalletTransactions(@PathVariable Long id) {
        return ResponseEntity.ok(customerService.getCustomerWalletTransactions(id));
    }

    @GetMapping("/{id}/orders")
    public ResponseEntity<List<OrderListDto>> getCustomerOrders(@PathVariable Long id) {
        return ResponseEntity.ok(customerService.getCustomerOrders(id));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/{id}/adjust-wallet")
    public ResponseEntity<Map<String, String>> adjustCustomerWallet(
            @PathVariable Long id,
            @Valid @RequestBody AdjustWalletRequest request
    ) {
        customerService.adjustCustomerWallet(id, request);
        String actionText = "REFUND".equalsIgnoreCase(request.getAction()) ? "Hoàn tiền / trừ ví" : "Cộng tiền ví";
        return ResponseEntity.ok(Collections.singletonMap("message", actionText + " thành công"));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> softDeleteCustomer(@PathVariable Long id) {
        customerService.softDeleteCustomer(id);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã xóa mềm khách hàng thành công"));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/soft-delete-batch")
    public ResponseEntity<Map<String, String>> softDeleteCustomersBatch(@RequestBody List<Long> ids) {
        customerService.softDeleteCustomersBatch(ids);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã xóa mềm các khách hàng đã chọn"));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/{id}/restore")
    public ResponseEntity<Map<String, String>> restoreCustomer(@PathVariable Long id) {
        customerService.restoreCustomer(id);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã khôi phục khách hàng thành công"));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/restore-batch")
    public ResponseEntity<Map<String, String>> restoreCustomersBatch(@RequestBody List<Long> ids) {
        customerService.restoreCustomersBatch(ids);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã khôi phục các khách hàng đã chọn"));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/{id}/request-hard-delete-otp")
    public ResponseEntity<Map<String, String>> requestHardDeleteOtp(
            @PathVariable Long id,
            Principal principal
    ) {
        customerService.requestHardDeleteOtp(id, principal != null ? principal.getName() : "admin");
        return ResponseEntity.ok(Collections.singletonMap("message", "Mã xác nhận bảo mật OTP đã được gửi về Telegram cá nhân của bạn"));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @DeleteMapping("/{id}/hard-delete")
    public ResponseEntity<Map<String, String>> hardDeleteCustomer(
            @PathVariable Long id,
            @RequestParam String otp,
            Principal principal
    ) {
        customerService.hardDeleteCustomer(id, otp, principal != null ? principal.getName() : "admin");
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã xóa vĩnh viễn khách hàng"));
    }
}
