package com.botshop.wallet.controller;

import com.botshop.wallet.repository.WalletRepository;
import com.botshop.wallet.entity.Wallet;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/wallets")
public class WalletController {
    
    private final WalletRepository repository;

    public WalletController(WalletRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public ResponseEntity<List<Wallet>> getAllWallets() {
        return ResponseEntity.ok(repository.findAll());
    }
}
