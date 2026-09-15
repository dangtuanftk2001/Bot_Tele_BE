package com.botshop.common.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class EncryptedStringConverterTest {

    private EncryptedStringConverter converter;

    @BeforeEach
    void setUp() {
        CryptoService cryptoService = new CryptoService();
        ReflectionTestUtils.setField(cryptoService, "encryptionKeyBase64",
                Base64.getEncoder().encodeToString(new byte[32]));
        cryptoService.init();
        converter = new EncryptedStringConverter(cryptoService);
    }

    @Test
    @DisplayName("Lưu DB: có tiền tố, không chứa plaintext, đọc lại đúng giá trị")
    void roundTrip_shouldEncryptAtRest() {
        String stored = converter.convertToDatabaseColumn("sepay-api-key-123");

        assertTrue(stored.startsWith(EncryptedStringConverter.PREFIX));
        assertFalse(stored.contains("sepay-api-key-123"));
        assertEquals("sepay-api-key-123", converter.convertToEntityAttribute(stored));
        assertTrue(stored.length() <= 1100);
    }

    @Test
    @DisplayName("Key dài tối đa 255 ký tự vẫn vừa cột VARCHAR(1100)")
    void maxLengthKey_shouldFitColumn() {
        assertTrue(converter.convertToDatabaseColumn("k".repeat(255)).length() <= 1100);
    }

    @Test
    @DisplayName("Dữ liệu plaintext cũ (trước V8): vẫn đọc được để app không chết khi nâng cấp")
    void legacyPlaintext_shouldBeReadable() {
        assertEquals("old-plain-key", converter.convertToEntityAttribute("old-plain-key"));
    }

    @Test
    @DisplayName("Có tiền tố nhưng ciphertext bị sửa: fail hard, không trả giá trị đoán")
    void tamperedCiphertext_shouldFail() {
        String stored = converter.convertToDatabaseColumn("sepay-api-key-123");
        String tampered = stored.substring(0, stored.length() - 4) + "AAAA";

        assertThrows(RuntimeException.class, () -> converter.convertToEntityAttribute(tampered));
    }

    @Test
    @DisplayName("null giữ nguyên null")
    void nullValues_shouldStayNull() {
        assertNull(converter.convertToDatabaseColumn(null));
        assertNull(converter.convertToEntityAttribute(null));
    }
}
