package com.botshop.common.security;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Mã hóa AES-GCM cột bí mật khi ghi DB (khóa webhook thanh toán): lộ backup / tài khoản DB read-only
 * không đủ để giả webhook cộng ví. Entity trong bộ nhớ vẫn là plaintext nên service/controller không đổi.
 *
 * Giá trị cũ lưu plaintext (trước V8, không có tiền tố) vẫn đọc được để app không chết khi nâng cấp;
 * được mã hóa lại ở lần Admin lưu key tiếp theo.
 */
@Slf4j
@Component
@Converter
public class EncryptedStringConverter implements AttributeConverter<String, String> {

    static final String PREFIX = "enc:v1:";

    private final CryptoService cryptoService;

    public EncryptedStringConverter(CryptoService cryptoService) {
        this.cryptoService = cryptoService;
    }

    @Override
    public String convertToDatabaseColumn(String plain) {
        return plain == null ? null : PREFIX + cryptoService.encrypt(plain);
    }

    @Override
    public String convertToEntityAttribute(String stored) {
        if (stored == null) {
            return null;
        }
        if (!stored.startsWith(PREFIX)) {
            log.warn("Phát hiện khóa bí mật lưu plaintext trong DB (dữ liệu trước V8). Hãy nhập lại key trong trang cấu hình để mã hóa.");
            return stored;
        }
        // Có tiền tố mà giải mã lỗi = sai ENCRYPTION_KEY hoặc dữ liệu bị sửa: fail hard, không đoán
        return cryptoService.decrypt(stored.substring(PREFIX.length()));
    }
}
