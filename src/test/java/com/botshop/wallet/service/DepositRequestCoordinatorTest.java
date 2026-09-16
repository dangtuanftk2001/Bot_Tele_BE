package com.botshop.wallet.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DepositRequestCoordinatorTest {

    @Mock private DepositRequestAttemptService attemptService;
    @Mock private DepositCodeGenerator depositCodeGenerator;

    @InjectMocks private DepositRequestCoordinator coordinator;

    private static final BigDecimal AMOUNT = new BigDecimal("50000");

    private DataIntegrityViolationException collision() {
        return new DataIntegrityViolationException("could not execute statement",
                new RuntimeException("Duplicate entry 'NAP_AAAA' for key 'uk_wallet_tx_deposit_request_code'"));
    }

    @Test
    @DisplayName("Trùng mã lần đầu: sinh mã mới và trả về mã đã commit thành công")
    void shouldRetryOnCollisionAndReturnCommittedCode() {
        when(depositCodeGenerator.get()).thenReturn("NAP_AAAA", "NAP_BBBB");
        doThrow(collision()).when(attemptService).persistAttempt(1L, AMOUNT, "NAP_AAAA");

        String code = coordinator.createDepositRequestWithNewCode(1L, AMOUNT);

        assertEquals("NAP_BBBB", code);
        verify(attemptService).persistAttempt(1L, AMOUNT, "NAP_AAAA");
        verify(attemptService).persistAttempt(1L, AMOUNT, "NAP_BBBB");
    }

    @Test
    @DisplayName("Lỗi toàn vẹn KHÔNG phải trùng mã: nổi lên nguyên trạng, không retry che lỗi thật")
    void shouldNotRetryOnUnrelatedIntegrityViolation() {
        when(depositCodeGenerator.get()).thenReturn("NAP_AAAA");
        DataIntegrityViolationException fkError = new DataIntegrityViolationException("insert failed",
                new RuntimeException("Cannot add or update a child row: foreign key constraint fails (fk_wallet_tx_wallet)"));
        doThrow(fkError).when(attemptService).persistAttempt(anyLong(), any(), anyString());

        DataIntegrityViolationException thrown = assertThrows(DataIntegrityViolationException.class,
                () -> coordinator.createDepositRequestWithNewCode(1L, AMOUNT));

        assertSame(fkError, thrown);
        verify(attemptService, times(1)).persistAttempt(anyLong(), any(), anyString());
    }

    @Test
    @DisplayName("Trùng liên tiếp hết số lần thử: ném exception RIÊNG để handler không bắt nhầm")
    void shouldThrowDedicatedExceptionAfterMaxAttempts() {
        when(depositCodeGenerator.get()).thenReturn("NAP_AAAA");
        doThrow(collision()).when(attemptService).persistAttempt(anyLong(), any(), anyString());

        assertThrows(DepositCodeGenerationException.class,
                () -> coordinator.createDepositRequestWithNewCode(1L, AMOUNT));

        verify(attemptService, times(DepositRequestCoordinator.MAX_ATTEMPTS))
                .persistAttempt(anyLong(), any(), anyString());
    }

    @Test
    @DisplayName("Không trùng: chỉ ghi đúng một lần")
    void shouldPersistOnceWhenNoCollision() {
        when(depositCodeGenerator.get()).thenReturn("NAP_CCCC");

        assertEquals("NAP_CCCC", coordinator.createDepositRequestWithNewCode(7L, AMOUNT));
        verify(attemptService, times(1)).persistAttempt(eq(7L), eq(AMOUNT), eq("NAP_CCCC"));
    }

    @Test
    @DisplayName("Mã sinh ra đúng dạng NAP_ + 12 hex hoa (webhook PAYMENT_CODE_PATTERN khớp được)")
    void generatorShouldProduceWebhookCompatibleCode() {
        String code = new DepositCodeGenerator().get();
        assertTrue(code.matches("NAP_[A-F0-9]{12}"), "Mã không khớp định dạng webhook: " + code);
    }
}
