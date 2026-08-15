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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class AccountImportService {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private AccountImportLogRepository importLogRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AccountService accountService;

    @Transactional
    public AccountImportLog importFromExcel(Long productId, MultipartFile file, String username) throws Exception {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new RuntimeException("Product not found"));

        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("User not found"));

        List<List<String>> accountDataList = parseExcelFile(file.getInputStream());

        AccountImportLog log = AccountImportLog.builder()
                .product(product)
                .source("EXCEL")
                .fileName(file.getOriginalFilename())
                .totalRows(accountDataList.size())
                .status("PROCESSING")
                .createdBy(user)
                .build();
        
        log = importLogRepository.save(log);

        int successCount = 0;
        int errorCount = 0;
        Set<String> batchFingerprints = new HashSet<>();
        List<Account> accountsToSave = new ArrayList<>();

        for (List<String> data : accountDataList) {
            if (data == null || data.isEmpty()) {
                errorCount++;
                continue;
            }
            
            String fingerprint = AccountService.calculateFingerprint(data);
            if (fingerprint != null) {
                if (batchFingerprints.contains(fingerprint) || accountRepository.existsByProductIdAndCredentialFingerprint(product.getId(), fingerprint)) {
                    errorCount++;
                    continue; // Bỏ qua bản ghi trùng
                }
                batchFingerprints.add(fingerprint);
            }

            accountsToSave.add(Account.builder()
                    .product(product)
                    .accountData(data)
                    .credentialFingerprint(fingerprint)
                    .status("AVAILABLE")
                    .importSource("EXCEL")
                    .importLog(log)
                    .build());
            successCount++;
        }

        if (!accountsToSave.isEmpty()) {
            accountRepository.saveAll(accountsToSave);
            accountService.updateProductStock(product);
        }

        log.setSuccessCount(successCount);
        log.setErrorCount(errorCount);
        log.setStatus("COMPLETED");
        return importLogRepository.save(log);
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
