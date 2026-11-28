package com.botshop.supplier.controller;

import com.botshop.supplier.dto.QuangTrucApiDtos;
import com.botshop.supplier.dto.SupplierAdminDtos;
import com.botshop.supplier.service.SupplierAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/suppliers")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class SupplierAdminController {

    private final SupplierAdminService supplierAdminService;

    @GetMapping
    public ResponseEntity<List<SupplierAdminDtos.SupplierConfigResponse>> listSuppliers() {
        return ResponseEntity.ok(supplierAdminService.listSuppliers());
    }

    @PostMapping
    public ResponseEntity<SupplierAdminDtos.SupplierConfigResponse> createSupplier(
            @RequestBody SupplierAdminDtos.CreateSupplierRequest request,
            Authentication authentication) {
        String adminUsername = authentication != null ? authentication.getName() : "ADMIN";
        return ResponseEntity.ok(supplierAdminService.createSupplier(request, adminUsername));
    }

    @GetMapping("/default")
    public ResponseEntity<SupplierAdminDtos.SupplierConfigResponse> getDefaultConfig() {
        return ResponseEntity.ok(supplierAdminService.getDefaultConfigResponse());
    }

    @PutMapping("/default")
    public ResponseEntity<SupplierAdminDtos.SupplierConfigResponse> updateDefaultConfig(
            @RequestBody SupplierAdminDtos.SupplierConfigUpdateRequest request,
            Authentication authentication) {
        String adminUsername = authentication != null ? authentication.getName() : "ADMIN";
        SupplierAdminDtos.SupplierConfigResponse saved = supplierAdminService.updateDefaultConfig(request, adminUsername);
        saved = refreshBuffIfNeeded(saved, request);
        return ResponseEntity.ok(saved);
    }

    @GetMapping("/{id}")
    public ResponseEntity<SupplierAdminDtos.SupplierConfigResponse> getSupplier(@PathVariable Long id) {
        return ResponseEntity.ok(supplierAdminService.getSupplierResponse(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<SupplierAdminDtos.SupplierConfigResponse> updateSupplier(
            @PathVariable Long id,
            @RequestBody SupplierAdminDtos.SupplierConfigUpdateRequest request,
            Authentication authentication) {
        String adminUsername = authentication != null ? authentication.getName() : "ADMIN";
        SupplierAdminDtos.SupplierConfigResponse saved = supplierAdminService.updateSupplier(id, request, adminUsername);
        saved = refreshBuffIfNeeded(saved, request);
        return ResponseEntity.ok(saved);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> deleteSupplier(
            @PathVariable Long id,
            Authentication authentication) {
        String adminUsername = authentication != null ? authentication.getName() : "ADMIN";
        supplierAdminService.deleteSupplier(id, adminUsername);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã xóa cấu hình nguồn hàng"));
    }

    @PostMapping("/test-connection")
    public ResponseEntity<SupplierAdminDtos.TestConnectionResponse> testDefaultConnection(
            @RequestBody(required = false) SupplierAdminDtos.TestConnectionRequest request) {
        return ResponseEntity.ok(supplierAdminService.testConnection(request));
    }

    @PostMapping("/{id}/test-connection")
    public ResponseEntity<SupplierAdminDtos.TestConnectionResponse> testConnection(
            @PathVariable Long id,
            @RequestBody(required = false) SupplierAdminDtos.TestConnectionRequest request) {
        return ResponseEntity.ok(supplierAdminService.testConnection(id, request));
    }

    @GetMapping("/remote-products")
    public ResponseEntity<List<SupplierAdminDtos.RemoteProductView>> getDefaultRemoteProducts(
            @RequestParam(defaultValue = "false") boolean refresh) {
        return ResponseEntity.ok(supplierAdminService.getRemoteProducts(refresh));
    }

    @GetMapping("/{id}/remote-products")
    public ResponseEntity<List<SupplierAdminDtos.RemoteProductView>> getRemoteProducts(
            @PathVariable Long id,
            @RequestParam(defaultValue = "false") boolean refresh) {
        return ResponseEntity.ok(supplierAdminService.getRemoteProducts(id, refresh));
    }

    @PostMapping("/import-products")
    public ResponseEntity<SupplierAdminDtos.ImportRemoteProductsResponse> importDefaultRemoteProducts(
            @RequestBody SupplierAdminDtos.ImportRemoteProductsRequest request) {
        return ResponseEntity.ok(supplierAdminService.importRemoteProducts(request));
    }

    @PostMapping("/{id}/import-products")
    public ResponseEntity<SupplierAdminDtos.ImportRemoteProductsResponse> importRemoteProducts(
            @PathVariable Long id,
            @RequestBody SupplierAdminDtos.ImportRemoteProductsRequest request) {
        return ResponseEntity.ok(supplierAdminService.importRemoteProducts(id, request));
    }

    @PostMapping("/sync-now")
    public ResponseEntity<SupplierAdminDtos.SyncNowResponse> syncDefaultNow() {
        return ResponseEntity.ok(supplierAdminService.syncNow());
    }

    @PostMapping("/{id}/sync-now")
    public ResponseEntity<SupplierAdminDtos.SyncNowResponse> syncNow(@PathVariable Long id) {
        return ResponseEntity.ok(supplierAdminService.syncNow(id));
    }

    @GetMapping("/{id}/customers")
    public ResponseEntity<QuangTrucApiDtos.CustomersResponse> getSupplierCustomers(
            @PathVariable Long id,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "100") int limit) {
        return ResponseEntity.ok(supplierAdminService.getQuangTrucCustomers(id, status, page, limit));
    }

    private SupplierAdminDtos.SupplierConfigResponse refreshBuffIfNeeded(
            SupplierAdminDtos.SupplierConfigResponse saved,
            SupplierAdminDtos.SupplierConfigUpdateRequest request) {
        boolean apiKeyUpdated = request != null && request.getApiKey() != null && !request.getApiKey().isBlank();
        if (Boolean.TRUE.equals(saved.getBuffEnabled()) && saved.isApiKeyConfigured()
                && (saved.getBuffUnitCostVnd() == null || apiKeyUpdated)) {
            return supplierAdminService.refreshBuffUnitCostIfNeeded(saved.getId(), apiKeyUpdated);
        }
        return saved;
    }
}
