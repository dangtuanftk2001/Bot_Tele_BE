package com.botshop.crypto.controller;

import com.botshop.crypto.dto.UsdtConfigDtos.*;
import com.botshop.crypto.service.UsdtPaymentConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@RestController
@RequestMapping("/api/v1/admin/usdt-config")
@PreAuthorize("hasAuthority('ADMIN') or hasRole('ADMIN')")
@RequiredArgsConstructor
public class UsdtPaymentConfigController {

    private final UsdtPaymentConfigService configService;

    @GetMapping
    public ResponseEntity<UsdtConfigDto> getConfig() {
        return ResponseEntity.ok(configService.getConfig());
    }

    @PutMapping
    public ResponseEntity<UsdtConfigDto> saveConfig(@RequestBody UsdtConfigSaveRequest request, Principal principal) {
        String actor = principal != null ? principal.getName() : null;
        return ResponseEntity.ok(configService.saveConfig(request, actor));
    }

    @PostMapping("/test-connection")
    public ResponseEntity<TestConnectionResponse> testConnection(
            @RequestBody TestConnectionRequest request,
            Principal principal
    ) {
        String actor = principal != null ? principal.getName() : null;
        return ResponseEntity.ok(configService.testConnection(request, actor));
    }
}
