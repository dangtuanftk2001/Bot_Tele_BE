package com.botshop.account.service;

import com.botshop.account.dto.AccountBulkImportRequest;
import com.botshop.account.dto.AccountDto;
import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.notification.event.AdminNotificationEvent;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AccountServiceNotificationTest {

    @Mock
    private AccountRepository accountRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private AccountService accountService;

    @Test
    @DisplayName("Thêm 1 tài khoản thủ công thành công -> Publish event INVENTORY với thông báo 'Đã thêm 1 tài khoản'")
    void addSingleAccount_success_shouldPublishNotificationEvent() {
        Product product = new Product();
        product.setId(10L);
        product.setName("Spotify Premium");

        AccountDto dto = new AccountDto();
        dto.setProductId(10L);
        dto.setAccountData(Arrays.asList("user@test.com", "pass123"));

        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(accountRepository.existsByProductIdAndCredentialFingerprint(eq(10L), anyString())).thenReturn(false);
        when(accountRepository.save(any(Account.class))).thenAnswer(invocation -> {
            Account a = invocation.getArgument(0);
            a.setId(55L);
            return a;
        });

        AccountDto result = accountService.addSingleAccount(dto);

        assertNotNull(result);
        ArgumentCaptor<AdminNotificationEvent> eventCaptor = ArgumentCaptor.forClass(AdminNotificationEvent.class);
        verify(eventPublisher, times(1)).publishEvent(eventCaptor.capture());

        AdminNotificationEvent event = eventCaptor.getValue();
        assertEquals("Nhập kho thành công", event.title());
        assertEquals("INVENTORY", event.type());
        assertEquals("10", event.referenceId());
        assertTrue(event.message().contains("Đã thêm 1 tài khoản vào sản phẩm \"Spotify Premium\""));
    }

    @Test
    @DisplayName("Nạp text hàng loạt thành công -> Publish event INVENTORY với số lượng bản ghi chính xác")
    void addBulkAccounts_success_shouldPublishNotificationEventWithCorrectCount() {
        Product product = new Product();
        product.setId(20L);
        product.setName("YouTube Premium");

        List<List<String>> dataList = Arrays.asList(
                Arrays.asList("yt1@gmail.com", "pass1"),
                Arrays.asList("yt2@gmail.com", "pass2"),
                Arrays.asList("yt3@gmail.com", "pass3")
        );

        AccountBulkImportRequest request = new AccountBulkImportRequest();
        request.setProductId(20L);
        request.setAccountDataList(dataList);

        when(productRepository.findById(20L)).thenReturn(Optional.of(product));
        when(accountRepository.findExistingFingerprints(eq(20L), anyCollection())).thenReturn(Collections.emptyList());

        int savedCount = accountService.addBulkAccounts(request);

        assertEquals(3, savedCount);
        verify(accountRepository, times(1)).findExistingFingerprints(eq(20L), anyCollection());
        verify(accountRepository, never()).existsByProductIdAndCredentialFingerprint(anyLong(), anyString());
        ArgumentCaptor<AdminNotificationEvent> eventCaptor = ArgumentCaptor.forClass(AdminNotificationEvent.class);
        verify(eventPublisher, times(1)).publishEvent(eventCaptor.capture());

        AdminNotificationEvent event = eventCaptor.getValue();
        assertEquals("Nhập kho thành công", event.title());
        assertEquals("INVENTORY", event.type());
        assertEquals("20", event.referenceId());
        assertTrue(event.message().contains("Đã nạp thêm 3 tài khoản vào sản phẩm \"YouTube Premium\""));
    }

    @Test
    @DisplayName("Nạp text hàng loạt bỏ qua bản ghi đã có trong DB và trùng trong batch, chỉ query 1 lần")
    void addBulkAccounts_skipsDbAndIntraBatchDuplicatesWithSingleLookup() {
        Product product = new Product();
        product.setId(21L);
        product.setName("Netflix");

        List<String> existingRow = Arrays.asList("dup_db@gmail.com", "pass1");
        List<String> freshRow = Arrays.asList("fresh@gmail.com", "pass2");
        List<String> duplicateInBatch = Arrays.asList(" fresh@gmail.com ", "pass2");
        String existingFp = AccountService.calculateFingerprint(existingRow);

        AccountBulkImportRequest request = new AccountBulkImportRequest();
        request.setProductId(21L);
        request.setAccountDataList(Arrays.asList(existingRow, freshRow, duplicateInBatch));

        when(productRepository.findById(21L)).thenReturn(Optional.of(product));
        when(accountRepository.findExistingFingerprints(eq(21L), anyCollection()))
                .thenReturn(List.of(existingFp));

        int savedCount = accountService.addBulkAccounts(request);

        assertEquals(1, savedCount);
        verify(accountRepository, times(1)).findExistingFingerprints(eq(21L), anyCollection());
    }

    @Test
    @DisplayName("Nạp hơn 500 bản ghi chia lô truy vấn fingerprint theo batch 500")
    void findExistingFingerprintsInChunks_splitsLargeInputIntoBatchesOf500() {
        List<String> candidates = java.util.stream.IntStream.range(0, 501)
                .mapToObj(i -> "fp_" + i)
                .toList();
        when(accountRepository.findExistingFingerprints(eq(99L), anyCollection()))
                .thenReturn(Collections.emptyList());

        AccountService.findExistingFingerprintsInChunks(accountRepository, 99L, candidates);

        verify(accountRepository, times(2)).findExistingFingerprints(eq(99L), anyCollection());
    }

    @Test
    @DisplayName("Nạp text hàng loạt nhưng tất cả đều rỗng hoặc trùng -> Không publish event")
    void addBulkAccounts_allDuplicates_shouldNotPublishEvent() {
        Product product = new Product();
        product.setId(20L);
        product.setName("YouTube Premium");

        AccountBulkImportRequest request = new AccountBulkImportRequest();
        request.setProductId(20L);
        request.setAccountDataList(Collections.emptyList());

        when(productRepository.findById(20L)).thenReturn(Optional.of(product));

        int savedCount = accountService.addBulkAccounts(request);

        assertEquals(0, savedCount);
        verify(eventPublisher, never()).publishEvent(any());
    }
}
