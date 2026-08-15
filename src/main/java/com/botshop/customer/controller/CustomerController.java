package com.botshop.customer.controller;

import com.botshop.common.dto.PageResponse;
import com.botshop.customer.dto.TelegramCustomerDto;
import com.botshop.customer.service.CustomerService;
import com.botshop.order.dto.OrderListDto;
import com.botshop.wallet.dto.WalletTransactionDto;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> softDeleteCustomer(@PathVariable Long id) {
        customerService.softDeleteCustomer(id);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã xóa mềm khách hàng thành công"));
    }

    @PostMapping("/soft-delete-batch")
    public ResponseEntity<Map<String, String>> softDeleteCustomersBatch(@RequestBody List<Long> ids) {
        customerService.softDeleteCustomersBatch(ids);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã xóa mềm các khách hàng đã chọn"));
    }

    @PostMapping("/{id}/restore")
    public ResponseEntity<Map<String, String>> restoreCustomer(@PathVariable Long id) {
        customerService.restoreCustomer(id);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã khôi phục khách hàng thành công"));
    }

    @PostMapping("/restore-batch")
    public ResponseEntity<Map<String, String>> restoreCustomersBatch(@RequestBody List<Long> ids) {
        customerService.restoreCustomersBatch(ids);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã khôi phục các khách hàng đã chọn"));
    }

    @DeleteMapping("/{id}/hard-delete")
    public ResponseEntity<Map<String, String>> hardDeleteCustomer(@PathVariable Long id) {
        customerService.hardDeleteCustomer(id);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã xóa vĩnh viễn khách hàng"));
    }
}
