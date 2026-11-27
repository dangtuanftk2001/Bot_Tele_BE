package com.botshop.account.service;

import com.botshop.account.entity.AccountImportLog;
import com.botshop.account.repository.AccountImportLogRepository;
import com.botshop.account.repository.AccountRepository;
import com.botshop.bot.BroadcastService;
import com.botshop.notification.event.AdminNotificationEvent;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AccountImportServiceNotificationTest {

    @Mock
    private AccountRepository accountRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private AccountImportLogRepository importLogRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AccountService accountService;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private BroadcastService broadcastService;

    @InjectMocks
    private AccountImportService accountImportService;

    private byte[] createMockExcel(int rowCount) throws Exception {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Accounts");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Username");
            header.createCell(1).setCellValue("Password");

            for (int i = 1; i <= rowCount; i++) {
                Row row = sheet.createRow(i);
                row.createCell(0).setCellValue("user" + i + "@gmail.com");
                row.createCell(1).setCellValue("pass" + i);
            }
            workbook.write(bos);
            return bos.toByteArray();
        }
    }

    @Test
    @DisplayName("Import Excel thành công -> Publish event INVENTORY với successCount")
    void importFromExcel_success_shouldPublishNotificationEvent() throws Exception {
        Product product = new Product();
        product.setId(30L);
        product.setName("Canva Pro");

        User user = new User();
        user.setId(1L);
        user.setUsername("admin");

        byte[] excelBytes = createMockExcel(2);
        MockMultipartFile file = new MockMultipartFile("file", "canva_accounts.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        when(productRepository.findById(30L)).thenReturn(Optional.of(product));
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(user));
        when(importLogRepository.save(any(AccountImportLog.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(accountRepository.findExistingFingerprints(eq(30L), anyCollection())).thenReturn(Collections.emptyList());

        AccountImportLog result = accountImportService.importFromExcel(30L, file, "admin", false);

        assertNotNull(result);
        assertEquals(2, result.getSuccessCount());
        verify(accountRepository, times(1)).findExistingFingerprints(eq(30L), anyCollection());
        verify(accountRepository, never()).existsByProductIdAndCredentialFingerprint(anyLong(), anyString());

        ArgumentCaptor<AdminNotificationEvent> eventCaptor = ArgumentCaptor.forClass(AdminNotificationEvent.class);
        verify(eventPublisher, times(1)).publishEvent(eventCaptor.capture());

        AdminNotificationEvent event = eventCaptor.getValue();
        assertEquals("Nhập kho Excel thành công", event.title());
        assertEquals("INVENTORY", event.type());
        assertEquals("30", event.referenceId());
        assertTrue(event.message().contains("Đã nạp thành công 2 tài khoản vào sản phẩm \"Canva Pro\""));
    }

    @Test
    @DisplayName("Import Excel bỏ qua dòng đã tồn tại trong DB và đếm errorCount đúng")
    void importFromExcel_skipsExistingDbFingerprintAndCountsError() throws Exception {
        Product product = new Product();
        product.setId(31L);
        product.setName("Canva Pro");

        User user = new User();
        user.setId(1L);
        user.setUsername("admin");

        byte[] excelBytes = createMockExcel(2);
        MockMultipartFile file = new MockMultipartFile("file", "canva_accounts.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes);

        String existingFp = AccountService.calculateFingerprint(List.of("user1@gmail.com", "pass1"));

        when(productRepository.findById(31L)).thenReturn(Optional.of(product));
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(user));
        when(importLogRepository.save(any(AccountImportLog.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(accountRepository.findExistingFingerprints(eq(31L), anyCollection())).thenReturn(List.of(existingFp));

        AccountImportLog result = accountImportService.importFromExcel(31L, file, "admin", false);

        assertEquals(1, result.getSuccessCount());
        assertEquals(1, result.getErrorCount());
        verify(accountRepository, times(1)).findExistingFingerprints(eq(31L), anyCollection());
    }
}
