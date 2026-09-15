package com.botshop.wallet.service;

import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.wallet.entity.Wallet;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.repository.WalletRepository;
import com.botshop.wallet.repository.WalletTransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WalletServiceIdempotencyTest {

    @Mock private WalletRepository walletRepository;
    @Mock private WalletTransactionRepository transactionRepository;
    @Mock private TelegramCustomerRepository customerRepository;
    @Mock private NotificationService notificationService;

    @InjectMocks
    private WalletService walletService;

    private WalletTransaction existingTx(long telegramId, String type, String amount) {
        TelegramCustomer customer = TelegramCustomer.builder().id(9L).telegramId(telegramId).build();
        Wallet wallet = new Wallet();
        wallet.setCustomer(customer);
        return WalletTransaction.builder().id(1L).wallet(wallet).type(type).amount(new BigDecimal(amount)).build();
    }

    @Test
    @DisplayName("Khóa REFUND_ORDER_1 đã bị chiếm bởi giao dịch loại khác: throw, không trả nhầm giao dịch cũ")
    void refund_whenKeyUsedByDifferentType_shouldThrow() {
        when(transactionRepository.findByIdempotencyKey("REFUND_ORDER_1"))
                .thenReturn(Optional.of(existingTx(777L, "ADMIN_ADJUST_SUB", "-100000")));

        assertThrows(IllegalStateException.class, () ->
                walletService.refundToWallet(777L, new BigDecimal("100000"), null, "REFUND_ORDER_1", "hoàn"));
        verify(walletRepository, never()).save(any());
    }

    @Test
    @DisplayName("Khóa nạp tiền trùng nhưng khác ví: throw")
    void deposit_whenKeyUsedByAnotherWallet_shouldThrow() {
        when(transactionRepository.findByIdempotencyKey("SEPAY_DEP_1"))
                .thenReturn(Optional.of(existingTx(111L, "DEPOSIT", "50000")));

        assertThrows(IllegalStateException.class, () ->
                walletService.deposit(777L, new BigDecimal("50000"), "NAP_1", "SEPAY_DEP_1"));
    }

    @Test
    @DisplayName("Retry đúng cùng thao tác (cùng ví, loại, số tiền): trả giao dịch cũ, không cộng lần 2")
    void deposit_whenSameOperationRetried_shouldReturnExisting() {
        WalletTransaction existing = existingTx(777L, "DEPOSIT", "50000");
        when(transactionRepository.findByIdempotencyKey("SEPAY_DEP_1")).thenReturn(Optional.of(existing));

        assertSame(existing, walletService.deposit(777L, new BigDecimal("50000.00"), "NAP_1", "SEPAY_DEP_1"));
        verify(walletRepository, never()).save(any());
    }

    @Test
    @DisplayName("Điều chỉnh ví lưu khóa trong namespace ADMIN_ADJUST: nên requestId 'REFUND_ORDER_1' không chiếm được khóa hệ thống")
    void adminAdjust_shouldNamespaceRequestId() {
        TelegramCustomer customer = TelegramCustomer.builder().id(9L).telegramId(777L).build();
        Wallet wallet = new Wallet();
        wallet.setCustomer(customer);
        wallet.setBalance(BigDecimal.ZERO);
        when(customerRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(customer));
        when(walletRepository.findByCustomerIdForUpdate(9L)).thenReturn(Optional.of(wallet));
        when(transactionRepository.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
        when(transactionRepository.saveAndFlush(any(WalletTransaction.class))).thenAnswer(inv -> inv.getArgument(0));

        walletService.adminAdjust(9L, new BigDecimal("1000"), "test", "REFUND_ORDER_1");

        ArgumentCaptor<WalletTransaction> captor = ArgumentCaptor.forClass(WalletTransaction.class);
        verify(transactionRepository).saveAndFlush(captor.capture());
        assertEquals("ADMIN_ADJUST:REFUND_ORDER_1", captor.getValue().getIdempotencyKey());
        verify(transactionRepository, never()).findByIdempotencyKey("REFUND_ORDER_1");
    }
}
