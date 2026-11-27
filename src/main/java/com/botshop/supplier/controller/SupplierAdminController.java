package com.botshop.supplier.controller;

import com.botshop.supplier.dto.SupplierAdminDtos;
import com.botshop.supplier.service.SupplierAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/suppliers")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class SupplierAdminController {

    private final SupplierAdminService supplierAdminService;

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
        boolean apiKeyUpdated = request != null && request.getApiKey() != null && !request.getApiKey().isBlank();
        if (Boolean.TRUE.equals(saved.getBuffEnabled()) && saved.isApiKeyConfigured()
                && (saved.getBuffUnitCostVnd() == null || apiKeyUpdated)) {
            saved = supplierAdminService.refreshBuffUnitCostIfNeeded(saved.getId(), apiKeyUpdated);
        }
        return ResponseEntity.ok(saved);
    }

    @PostMapping("/test-connection")
    public ResponseEntity<SupplierAdminDtos.TestConnectionResponse> testConnection(
            @RequestBody(required = false) SupplierAdminDtos.TestConnectionRequest request) {
        return ResponseEntity.ok(supplierAdminService.testConnection(request));
    }

    @GetMapping("/remote-products")
    public ResponseEntity<List<SupplierAdminDtos.RemoteProductView>> getRemoteProducts() {
        return ResponseEntity.ok(supplierAdminService.getRemoteProducts());
    }

    @PostMapping("/import-products")
    public ResponseEntity<SupplierAdminDtos.ImportRemoteProductsResponse> importRemoteProducts(
            @RequestBody SupplierAdminDtos.ImportRemoteProductsRequest request) {
        return ResponseEntity.ok(supplierAdminService.importRemoteProducts(request));
    }

    @PostMapping("/sync-now")
    public ResponseEntity<SupplierAdminDtos.SyncNowResponse> syncNow() {
        return ResponseEntity.ok(supplierAdminService.syncNow());
    }
}
