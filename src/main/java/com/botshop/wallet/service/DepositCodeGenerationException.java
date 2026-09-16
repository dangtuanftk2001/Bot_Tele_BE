package com.botshop.wallet.service;

/**
 * Không sinh được mã nạp tiền duy nhất sau nhiều lần thử. Exception riêng để handler không bắt nhầm
 * các IllegalStateException khác rồi báo sai nguyên nhân cho khách.
 */
public class DepositCodeGenerationException extends RuntimeException {

    public DepositCodeGenerationException(String message) {
        super(message);
    }
}
