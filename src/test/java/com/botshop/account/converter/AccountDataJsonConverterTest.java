package com.botshop.account.converter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AccountDataJsonConverterTest {

    private final AccountDataJsonConverter converter = new AccountDataJsonConverter();

    @Test
    @DisplayName("1. Đọc mảng JSON chuẩn: ['user', 'pass']")
    void testStandardJsonArray() {
        String dbData = "[\"netflix_user@gmail.com\", \"Pass@123456\", \"PIN: 9999\"]";
        List<String> result = converter.convertToEntityAttribute(dbData);

        assertNotNull(result);
        assertEquals(3, result.size());
        assertEquals("netflix_user@gmail.com", result.get(0));
        assertEquals("Pass@123456", result.get(1));
        assertEquals("PIN: 9999", result.get(2));
    }

    @Test
    @DisplayName("2. Đọc JSON String scalar: 'single_string'")
    void testJsonStringScalar() {
        String dbData = "\"https://spotify.com/invite/link_123\"";
        List<String> result = converter.convertToEntityAttribute(dbData);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("https://spotify.com/invite/link_123", result.get(0));
    }

    @Test
    @DisplayName("3. Đọc mảng chứa hỗn hợp Object và Number")
    void testMixedArray() {
        String dbData = "[{\"role\":\"master\"}, \"abc\", 12345]";
        List<String> result = converter.convertToEntityAttribute(dbData);

        assertNotNull(result);
        assertEquals(3, result.size());
        assertEquals("{\"role\":\"master\"}", result.get(0));
        assertEquals("abc", result.get(1));
        assertEquals("12345", result.get(2));
    }

    @Test
    @DisplayName("4. Fallback chuỗi raw không có ngoặc kép")
    void testRawTextFallback() {
        String dbData = "raw_username:raw_password";
        List<String> result = converter.convertToEntityAttribute(dbData);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("raw_username:raw_password", result.get(0));
    }

    @Test
    @DisplayName("5. Đọc null hoặc chuỗi rỗng")
    void testNullAndEmptyRead() {
        assertTrue(converter.convertToEntityAttribute(null).isEmpty());
        assertTrue(converter.convertToEntityAttribute("").isEmpty());
        assertTrue(converter.convertToEntityAttribute("   ").isEmpty());
    }

    @Test
    @DisplayName("6. Ghi danh sách thành JSON mảng (hỗ trợ Unicode tiếng Việt và ký tự đặc biệt)")
    void testConvertToDatabaseColumn() {
        List<String> input = List.of("Tài khoản VIP Tiếng Việt", "P@ss#w0rd!$%^&*()", "Ghi chú đặc biệt");
        String json = converter.convertToDatabaseColumn(input);

        assertNotNull(json);
        assertTrue(json.startsWith("[") && json.endsWith("]"));
        assertTrue(json.contains("Tài khoản VIP Tiếng Việt"));
        assertTrue(json.contains("P@ss#w0rd!$%^&*()"));
    }

    @Test
    @DisplayName("7. Ghi null hoặc danh sách rỗng")
    void testWriteNullAndEmpty() {
        assertNull(converter.convertToDatabaseColumn(null));
        assertEquals("[]", converter.convertToDatabaseColumn(List.of()));
    }
}
