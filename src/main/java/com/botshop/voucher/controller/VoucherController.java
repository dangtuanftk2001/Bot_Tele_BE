package com.botshop.voucher.controller;

import com.botshop.common.dto.PageResponse;
import com.botshop.voucher.dto.*;
import com.botshop.voucher.service.VoucherService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/vouchers")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ADMIN')")
public class VoucherController {

    private final VoucherService voucherService;

    @GetMapping
    public ResponseEntity<PageResponse<VoucherDto>> getVouchers(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false, defaultValue = "ALL") String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(voucherService.getVouchers(keyword, status, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<VoucherDto> getVoucherById(@PathVariable Long id) {
        return ResponseEntity.ok(voucherService.getVoucherById(id));
    }

    @PostMapping
    public ResponseEntity<VoucherDto> createVoucher(@Valid @RequestBody VoucherCreateRequest request) {
        return ResponseEntity.ok(voucherService.createVoucher(request));
    }

    @PutMapping("/{id}")
    public ResponseEntity<VoucherDto> updateVoucher(@PathVariable Long id, @Valid @RequestBody VoucherUpdateRequest request) {
        return ResponseEntity.ok(voucherService.updateVoucher(id, request));
    }

    @PatchMapping("/{id}/toggle")
    public ResponseEntity<Void> toggleActive(@PathVariable Long id) {
        voucherService.toggleActive(id);
        return ResponseEntity.ok().build();
    }

    // Chuyển vào thùng rác (Soft Delete)
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> moveToTrash(@PathVariable Long id) {
        voucherService.moveToTrash(id);
        return ResponseEntity.ok().build();
    }

    // Khôi phục từ thùng rác
    @PatchMapping("/{id}/restore")
    public ResponseEntity<VoucherDto> restoreFromTrash(@PathVariable Long id) {
        return ResponseEntity.ok(voucherService.restoreFromTrash(id));
    }

    // Xóa vĩnh viễn khỏi Database (Hard Delete)
    @DeleteMapping("/{id}/hard-delete")
    public ResponseEntity<Void> hardDelete(@PathVariable Long id) {
        voucherService.hardDelete(id);
        return ResponseEntity.ok().build();
    }
}
