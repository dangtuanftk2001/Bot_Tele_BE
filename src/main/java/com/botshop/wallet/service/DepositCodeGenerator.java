package com.botshop.wallet.service;

import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Sinh mã nạp tiền. Tách thành bean riêng để test ép trùng mã mà không cần chạm database.
 *
 * <p>12 ký tự hex đầu của UUIDv4 = 48 bit ngẫu nhiên thật (nibble version nằm ở vị trí 12, ngoài
 * khoảng này). Chốt chặn cho trường hợp trùng là uk_wallet_tx_deposit_request_code, không phải
 * độ dài mã — đổi độ dài sẽ kéo theo PAYMENT_CODE_PATTERN của webhook.
 */
@Component
public class DepositCodeGenerator implements Supplier<String> {

    public static final String PREFIX = "NAP_";
    static final int HEX_LENGTH = 12;

    @Override
    public String get() {
        return PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, HEX_LENGTH).toUpperCase();
    }
}
