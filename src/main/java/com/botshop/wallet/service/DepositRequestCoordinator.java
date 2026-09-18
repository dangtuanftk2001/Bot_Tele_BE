package com.botshop.wallet.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * Sinh mã nạp duy nhất rồi ghi yêu cầu nạp tiền, retry khi đụng ràng buộc trùng mã.
 *
 * <p>KHÔNG được đánh {@code @Transactional} ở đây, và KHÔNG được gộp với
 * {@link DepositRequestAttemptService}: mỗi lần thử phải là một transaction riêng để lần trùng mã
 * rollback sạch trước khi sinh mã mới.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DepositRequestCoordinator {

    static final int MAX_ATTEMPTS = 5;
    static final String DEPOSIT_CODE_CONSTRAINT = "uk_wallet_tx_deposit_request_code";

    private final DepositRequestAttemptService attemptService;
    private final DepositCodeGenerator depositCodeGenerator;

    /** @return mã nạp đã commit thành công, đảm bảo không trùng với yêu cầu nạp nào khác. */
    public String createDepositRequestWithNewCode(Long telegramId, BigDecimal amount) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            String code = depositCodeGenerator.get();
            try {
                attemptService.persistAttempt(telegramId, amount, code);
                return code;
            } catch (DataIntegrityViolationException ex) {
                // Chỉ trùng mã mới được retry. Lỗi khóa ngoại, sai kiểu, vượt precision... phải nổi
                // lên nguyên trạng, nếu không sẽ bị che và khách nhận thông báo sai nguyên nhân.
                if (!isDepositCodeCollision(ex)) {
                    throw ex;
                }
                log.warn("Mã nạp {} đã tồn tại, sinh lại (lần thử {}/{})", code, attempt, MAX_ATTEMPTS);
            }
        }
        throw new DepositCodeGenerationException(
                "Không sinh được mã nạp tiền duy nhất sau " + MAX_ATTEMPTS + " lần thử");
    }

    static boolean isDepositCodeCollision(DataIntegrityViolationException ex) {
        Throwable rootCause = NestedExceptionUtils.getMostSpecificCause(ex);
        String message = rootCause.getMessage() != null ? rootCause.getMessage().toLowerCase(Locale.ROOT) : "";
        return message.contains(DEPOSIT_CODE_CONSTRAINT);
    }
}
