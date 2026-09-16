package com.botshop.wallet.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/**
 * Một lần thử ghi yêu cầu nạp tiền, trong transaction RIÊNG.
 *
 * <p>Bean tách khỏi {@link DepositRequestCoordinator} là bắt buộc: vòng lặp retry gọi qua {@code this}
 * sẽ bỏ qua proxy AOP và mất luôn transaction riêng.
 *
 * <p>REQUIRES_NEW tường minh chứ không dựa vào việc caller hiện không có transaction: nếu sau này có
 * caller nằm trong một transaction khác, lần trùng mã đầu tiên sẽ đánh dấu cả transaction ngoài là
 * rollback-only và mọi thứ sau đó đều hỏng.
 */
@Service
@RequiredArgsConstructor
public class DepositRequestAttemptService {

    private final WalletService walletService;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void persistAttempt(Long telegramId, BigDecimal amount, String referenceCode) {
        walletService.createDepositRequest(telegramId, amount, referenceCode);
    }
}
