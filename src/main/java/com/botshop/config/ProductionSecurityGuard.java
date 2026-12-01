package com.botshop.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Ràng buộc bảo mật bắt buộc khi khởi chạy với profile Production (`prod` / `production`):
 * - Cưỡng chế kết nối Database qua TLS (`useSSL=true`, `requireSSL=true`, cấm `allowPublicKeyRetrieval=true`).
 * - Cưỡng chế giới hạn CORS đúng domain Web Admin, cấm wildcard `*`.
 */
@Component
@Profile({"prod", "production"})
public class ProductionSecurityGuard {

    @Value("${spring.datasource.url:}")
    private String datasourceUrl;

    @Value("${app.cors.allowed-origins:}")
    private String corsAllowedOrigins;

    @PostConstruct
    public void verifyProductionPosture() {
        validateProductionDatasourceTls(datasourceUrl);
        validateProductionCorsOrigins(corsAllowedOrigins);
    }

    public static void validateProductionDatasourceTls(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("PRODUCTION_SECURITY_ERROR: Thiếu spring.datasource.url.");
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("jdbc:h2:")) {
            throw new IllegalStateException("PRODUCTION_SECURITY_ERROR: Không được dùng H2 trên Production.");
        }
        if (lower.contains("usessl=false") || lower.contains("sslmode=disabled") || lower.contains("sslmode=preferred")) {
            throw new IllegalStateException("PRODUCTION_SECURITY_ERROR: Database Production bắt buộc bật TLS (useSSL=true&requireSSL=true hoặc sslMode=REQUIRED/VERIFY_CA/VERIFY_IDENTITY).");
        }
        boolean hasLegacyRequireSsl = lower.contains("usessl=true") && lower.contains("requiressl=true");
        boolean hasModernSslMode = lower.contains("sslmode=required")
                || lower.contains("sslmode=verify_ca")
                || lower.contains("sslmode=verify_identity");
        if (!hasLegacyRequireSsl && !hasModernSslMode) {
            throw new IllegalStateException("PRODUCTION_SECURITY_ERROR: Database Production bắt buộc dùng TLS bắt buộc (useSSL=true&requireSSL=true hoặc sslMode=REQUIRED/VERIFY_CA/VERIFY_IDENTITY).");
        }
        if (lower.contains("allowpublickeyretrieval=true")) {
            throw new IllegalStateException("PRODUCTION_SECURITY_ERROR: Cấm allowPublicKeyRetrieval=true trên Production.");
        }
    }

    public static void validateProductionCorsOrigins(String originsCsv) {
        if (originsCsv == null || originsCsv.isBlank()) {
            throw new IllegalStateException("PRODUCTION_SECURITY_ERROR: CORS_ALLOWED_ORIGINS bắt buộc phải cấu hình domain Web Admin trên Production.");
        }
        int validCount = 0;
        for (String raw : originsCsv.split(",")) {
            String origin = raw.trim();
            if (origin.isEmpty()) continue;
            if ("*".equals(origin) || origin.contains("*")) {
                throw new IllegalStateException("PRODUCTION_SECURITY_ERROR: Cấm sử dụng wildcard CORS (*) trên Production.");
            }
            if (!origin.toLowerCase(Locale.ROOT).startsWith("https://")) {
                throw new IllegalStateException("PRODUCTION_SECURITY_ERROR: CORS_ALLOWED_ORIGINS trên Production bắt buộc dùng HTTPS: " + origin);
            }
            validCount++;
        }
        if (validCount == 0) {
            throw new IllegalStateException("PRODUCTION_SECURITY_ERROR: Không có origin Web Admin hợp lệ nào trong CORS_ALLOWED_ORIGINS.");
        }
    }
}
