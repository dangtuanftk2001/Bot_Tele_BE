package com.botshop.account.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class CredentialMasker {

    public static final String MASK = "••••••••";

    private CredentialMasker() {
    }

    public static List<String> schemaOf(String accountFormat) {
        return (accountFormat != null && !accountFormat.trim().isEmpty())
                ? Arrays.stream(accountFormat.split("\\|")).map(String::trim).toList()
                : List.of("Tài khoản", "Mật khẩu");
    }

    /** Che các cột có tên giống bí mật (dùng khi Admin chọn account giao tay). */
    public static List<String> maskSecretFields(List<String> raw, List<String> schema) {
        if (raw == null) return List.of();
        List<String> masked = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            String field = i < schema.size() ? schema.get(i).toLowerCase() : "";
            boolean secret = field.contains("pass") || field.contains("mật khẩu") || field.contains("2fa")
                    || field.contains("secret") || field.contains("token");
            masked.add(secret ? MASK : raw.get(i));
        }
        return masked;
    }

    /** Chỉ giữ cột đầu (thường là email/username) để STAFF nhận diện, che toàn bộ phần còn lại. */
    public static List<String> maskAllButFirst(List<String> raw) {
        if (raw == null) return List.of();
        List<String> masked = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            masked.add(i == 0 ? raw.get(i) : MASK);
        }
        return masked;
    }
}
