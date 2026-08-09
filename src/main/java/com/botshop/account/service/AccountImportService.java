package com.botshop.account.service;

import com.botshop.account.entity.Account;
import com.botshop.account.entity.AccountImportLog;
import com.botshop.account.repository.AccountImportLogRepository;
import com.botshop.product.entity.Product;
import com.botshop.user.User;
import com.botshop.account.repository.AccountRepository;
import com.botshop.product.repository.ProductRepository;
import com.botshop.user.UserRepository;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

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
        List<Account> accountsToSave = new ArrayList<>();

        for (List<String> data : accountDataList) {
            if (data == null || data.isEmpty()) {
                errorCount++;
                continue;
            }
            
            accountsToSave.add(Account.builder()
                    .product(product)
                    .accountData(data)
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
            for (Row row : sheet) {
                List<String> rowData = new ArrayList<>();
                boolean hasData = false;
                for (int i = 0; i < Math.max(row.getLastCellNum(), 1); i++) {
                    Cell cell = row.getCell(i);
                    if (cell != null) {
                        cell.setCellType(CellType.STRING);
                        String value = cell.getStringCellValue();
                        rowData.add(value != null ? value.trim() : "");
                        if (value != null && !value.trim().isEmpty()) hasData = true;
                    } else {
                        rowData.add("");
                    }
                }
                if (hasData) {
                    dataList.add(rowData);
                }
            }
        }
        return dataList;
    }
}


