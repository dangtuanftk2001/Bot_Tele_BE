package com.botshop.wallet.controller;

import com.botshop.wallet.service.WalletService;
import com.botshop.wallet.dto.WalletDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/wallets")
public class WalletController {
    
    private final WalletService service;

    public WalletController(WalletService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<List<WalletDto>> getAllWallets() {
        return ResponseEntity.ok(service.getAllWallets());
    }
}
