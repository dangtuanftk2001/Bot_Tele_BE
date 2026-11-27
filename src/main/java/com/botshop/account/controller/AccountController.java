package com.botshop.account.controller;

import com.botshop.common.dto.PageResponse;
import com.botshop.account.dto.AccountBulkDeleteRequest;
import com.botshop.account.dto.AccountBulkDeleteResponse;
import com.botshop.account.dto.AccountBulkImportRequest;
import com.botshop.account.dto.AccountDto;
import com.botshop.account.entity.AccountImportLog;
import com.botshop.account.service.AccountImportService;
import com.botshop.account.service.AccountService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;

@RestController
@RequestMapping("/api/v1/accounts")
@PreAuthorize("hasAnyAuthority('ADMIN', 'STAFF')")
public class AccountController {

    @Autowired
    private AccountService accountService;

    @Autowired
    private AccountImportService accountImportService;

    @GetMapping
    public ResponseEntity<PageResponse<AccountDto>> getAccounts(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            Authentication authentication
    ) {
        boolean isAdmin = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> "ADMIN".equals(a.getAuthority()));
        return ResponseEntity.ok(accountService.getAccounts(keyword, productId, status, page, size, isAdmin));
    }

    @PostMapping
    public ResponseEntity<AccountDto> addSingleAccount(@Valid @RequestBody AccountDto accountDto) {
        return ResponseEntity.ok(accountService.addSingleAccount(accountDto));
    }

    @PostMapping("/bulk")
    public ResponseEntity<java.util.Map<String, String>> addBulkAccounts(@Valid @RequestBody AccountBulkImportRequest request) {
        int added = accountService.addBulkAccounts(request);
        return ResponseEntity.ok(java.util.Collections.singletonMap("message", "Successfully added " + added + " accounts."));
    }

    @PostMapping("/import/excel")
    public ResponseEntity<?> importFromExcel(@RequestParam("productId") Long productId,
                                             @RequestParam("file") MultipartFile file,
                                             @RequestParam(value = "notifyCustomers", defaultValue = "false") Boolean notifyCustomers,
                                             @RequestParam(value = "customMessage", required = false) String customMessage,
                                             @RequestParam(value = "costPrice", required = false) BigDecimal costPrice,
                                             Authentication authentication) {
        if (costPrice != null && costPrice.signum() < 0) {
            return ResponseEntity.badRequest().body(java.util.Collections.singletonMap("error", "Giá vốn không được âm"));
        }
        try {
            String username = authentication.getName();
            AccountImportLog log = accountImportService.importFromExcel(productId, file, username, notifyCustomers, customMessage, costPrice);
            return ResponseEntity.ok(log);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(java.util.Collections.singletonMap("error", "Import failed: " + e.getMessage()));
        }
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/bulk-delete")
    public ResponseEntity<AccountBulkDeleteResponse> deleteAccountsBulk(
            @Valid @RequestBody AccountBulkDeleteRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(accountService.deleteAccountsBulk(request.getAccountIds(), authentication.getName()));
    }

    // Xóa hàng khỏi kho không để lại dấu vết = phá kho: chỉ ADMIN, có audit
    @PreAuthorize("hasAuthority('ADMIN')")
    @DeleteMapping("/{id}")
    public ResponseEntity<java.util.Map<String, String>> deleteAccount(@PathVariable Long id, Authentication authentication) {
        accountService.deleteAccount(id, authentication.getName());
        return ResponseEntity.ok(java.util.Collections.singletonMap("message", "Account deleted successfully"));
    }
}
