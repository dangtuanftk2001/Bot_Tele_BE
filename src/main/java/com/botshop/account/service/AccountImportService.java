package com.botshop.account.service;

import com.botshop.account.entity.Account;
import com.botshop.account.entity.AccountImportLog;
import com.botshop.account.repository.AccountImportLogRepository;
import com.botshop.account.repository.AccountRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.botshop.notification.event.AdminNotificationEvent;
import org.springframework.context.ApplicationEventPublisher;
import lombok.RequiredArgsConstructor;

@Service
public class AccountImportService {

    private final AccountRepository accountRepository;
    private final ProductRepository productRepository;
    private final AccountImportLogRepository importLogRepository;
    private final UserRepository userRepository;
    private final AccountService accountService;
    private final ApplicationEventPublisher eventPublisher;
    private final com.botshop.bot.BroadcastService broadcastService;

    public AccountImportService(AccountRepository accountRepository,
                                ProductRepository productRepository,
                                AccountImportLogRepository importLogRepository,
                                UserRepository userRepository,
                                AccountService accountService,
                                ApplicationEventPublisher eventPublisher,
                                com.botshop.bot.BroadcastService broadcastService) {
        this.accountRepository = accountRepository;
        this.productRepository = productRepository;
        this.importLogRepository = importLogRepository;
        this.userRepository = userRepository;
        this.accountService = accountService;
        this.eventPublisher = eventPublisher;
        this.broadcastService = broadcastService;
    }

    @Transactional
    public AccountImportLog importFromExcel(Long productId, MultipartFile file, String username, Boolean notifyCustomers) throws Exception {
        return importFromExcel(productId, file, username, notifyCustomers, null, null);
    }

    @Transactional
    public AccountImportLog importFromExcel(Long productId, MultipartFile file, String username, Boolean notifyCustomers, String customMessage) throws Exception {
        return importFromExcel(productId, file, username, notifyCustomers, customMessage, null);
    }

    @Transactional
    public AccountImportLog importFromExcel(Long productId, MultipartFile file, String username, Boolean notifyCustomers, String customMessage, BigDecimal costPrice) throws Exception {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new RuntimeException("Product not found"));
        Product resolvedWarehouse = accountService.resolveWarehouseProduct(product);
        Product warehouse = resolvedWarehouse != null ? resolvedWarehouse : product;

        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("User not found"));

        List<List<String>> accountDataList = parseExcelFile(file.getInputStream());

        AccountImportLog log = AccountImportLog.builder()
                .product(warehouse)
                .source("EXCEL")
                .fileName(file.getOriginalFilename())
                .totalRows(accountDataList.size())
                .status("PROCESSING")
                .createdBy(user)
                .build();
        
        log = importLogRepository.save(log);

        String[] fingerprints = new String[accountDataList.size()];
        Set<String> candidateFingerprints = new LinkedHashSet<>();
        for (int i = 0; i < accountDataList.size(); i++) {
            List<String> data = accountDataList.get(i);
            if (data == null || data.isEmpty()) continue;
            String fingerprint = AccountService.calculateFingerprint(data);
            fingerprints[i] = fingerprint;
            if (fingerprint != null) {
                candidateFingerprints.add(fingerprint);
            }
        }

        Set<String> existingFingerprints = AccountService.findExistingFingerprintsInChunks(
                accountRepository, warehouse.getId(), candidateFingerprints);

        int successCount = 0;
        int errorCount = 0;
        Set<String> batchFingerprints = new HashSet<>();
        List<Account> accountsToSave = new ArrayList<>();
        BigDecimal effectiveCostPrice = AccountService.resolveEffectiveCostPrice(costPrice, product);

        for (int i = 0; i < accountDataList.size(); i++) {
            List<String> data = accountDataList.get(i);
            if (data == null || data.isEmpty()) {
                errorCount++;
                continue;
            }
            
            String fingerprint = fingerprints[i];
            if (fingerprint != null) {
                if (existingFingerprints.contains(fingerprint) || !batchFingerprints.add(fingerprint)) {
                    errorCount++;
                    continue; // Bỏ qua bản ghi trùng
                }
            }

            accountsToSave.add(Account.builder()
                    .product(warehouse)
                    .accountData(data)
                    .credentialFingerprint(fingerprint)
                    .status("AVAILABLE")
                    .importSource("EXCEL")
                    .importLog(log)
                    .costPrice(effectiveCostPrice)
                    .build());
            successCount++;
        }

        if (!accountsToSave.isEmpty()) {
            accountRepository.saveAll(accountsToSave);
            accountService.updateProductStock(warehouse);
        }

        log.setSuccessCount(successCount);
        log.setErrorCount(errorCount);
        log.setStatus("COMPLETED");
        AccountImportLog savedLog = importLogRepository.save(log);

        if (successCount > 0) {
            String errorMsg = errorCount > 0 ? " (bỏ qua " + errorCount + " dòng lỗi/trùng)" : "";
            eventPublisher.publishEvent(new AdminNotificationEvent(
                    "Nhập kho Excel thành công",
                    "Đã nạp thành công " + successCount + " tài khoản vào sản phẩm \"" + warehouse.getName() + "\"" + errorMsg,
                    "INVENTORY",
                    String.valueOf(warehouse.getId())
            ));

            if (Boolean.TRUE.equals(notifyCustomers)) {
                broadcastService.sendProductStockNotification(product, successCount, customMessage);
            }
        }

        return savedLog;
    }

    private List<List<String>> parseExcelFile(InputStream is) throws Exception {
        List<List<String>> dataList = new ArrayList<>();
        try (Workbook workbook = new XSSFWorkbook(is)) {
            Sheet sheet = workbook.getSheetAt(0);
            DataFormatter formatter = new DataFormatter();

            for (Row row : sheet) {
                if (row.getRowNum() == 0) continue; // Skip header

                List<String> rowData = new ArrayList<>();
                boolean hasContent = false;

                for (int i = 0; i < row.getLastCellNum(); i++) {
                    Cell cell = row.getCell(i, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                    if (cell != null) {
                        String cellVal = formatter.formatCellValue(cell).trim();
                        if (!cellVal.isEmpty()) {
                            hasContent = true;
                        }
                        rowData.add(cellVal);
                    } else {
                        rowData.add("");
                    }
                }

                if (hasContent) {
                    dataList.add(rowData);
                }
            }
        }
        return dataList;
    }
}
