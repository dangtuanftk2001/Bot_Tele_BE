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

        List<String> accountDataList = parseExcelFile(file.getInputStream());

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

        for (String data : accountDataList) {
            if (data == null || data.trim().isEmpty()) {
                errorCount++;
                continue;
            }
            
            accountsToSave.add(Account.builder()
                    .product(product)
                    .accountData(data.trim())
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

    private List<String> parseExcelFile(InputStream is) throws Exception {
        List<String> dataList = new ArrayList<>();
        try (Workbook workbook = new XSSFWorkbook(is)) {
            Sheet sheet = workbook.getSheetAt(0);
            for (Row row : sheet) {
                // Giả sử dữ liệu account nằm ở cột đầu tiên (index 0)
                Cell cell = row.getCell(0);
                if (cell != null) {
                    cell.setCellType(CellType.STRING);
                    String value = cell.getStringCellValue();
                    if (value != null && !value.trim().isEmpty()) {
                        dataList.add(value);
                    }
                }
            }
        }
        return dataList;
    }
}


