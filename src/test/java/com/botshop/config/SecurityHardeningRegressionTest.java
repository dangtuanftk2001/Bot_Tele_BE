package com.botshop.config;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử hồi quy bảo mật cho các hạng mục:
 * - Bắt buộc TLS database trên Production
 * - Giới hạn CORS theo domain Web Admin, cấm wildcard (*)
 * - Loại bỏ JWT khỏi query string SSE (/notifications/stream?token=...)
 */
class SecurityHardeningRegressionTest {

    @Test
    void productionSecurityGuardEnforcesDatabaseTlsAndRejectsInsecureUrls() {
        assertThrows(IllegalStateException.class, () ->
                ProductionSecurityGuard.validateProductionDatasourceTls(
                        "jdbc:mysql://localhost:3306/botshop?useSSL=false&allowPublicKeyRetrieval=true"));
        assertThrows(IllegalStateException.class, () ->
                ProductionSecurityGuard.validateProductionDatasourceTls(
                        "jdbc:mysql://tidb.cloud:4000/botshop?useSSL=true&allowPublicKeyRetrieval=true"));
        assertThrows(IllegalStateException.class, () ->
                ProductionSecurityGuard.validateProductionDatasourceTls("jdbc:h2:mem:prod"));

        assertDoesNotThrow(() ->
                ProductionSecurityGuard.validateProductionDatasourceTls(
                        "jdbc:mysql://tidb.cloud:4000/botshop?useSSL=true&requireSSL=true&verifyServerCertificate=true&allowPublicKeyRetrieval=false"));
        assertDoesNotThrow(() ->
                ProductionSecurityGuard.validateProductionDatasourceTls(
                        "jdbc:mysql://gateway01.ap-southeast-1.prod.aws.tidbcloud.com:4000/botshop?sslMode=VERIFY_IDENTITY&enabledTLSProtocols=TLSv1.2,TLSv1.3"));
        assertThrows(IllegalStateException.class, () ->
                ProductionSecurityGuard.validateProductionDatasourceTls(
                        "jdbc:mysql://tidb.cloud:4000/botshop?sslMode=DISABLED"));
    }

    @Test
    void productionSecurityGuardEnforcesExplicitHttpsAdminCorsOrigins() {
        assertThrows(IllegalStateException.class, () -> ProductionSecurityGuard.validateProductionCorsOrigins("*"));
        assertThrows(IllegalStateException.class, () -> ProductionSecurityGuard.validateProductionCorsOrigins(""));
        assertThrows(IllegalStateException.class, () -> ProductionSecurityGuard.validateProductionCorsOrigins("https://*.vercel.app"));
        assertThrows(IllegalStateException.class, () -> ProductionSecurityGuard.validateProductionCorsOrigins("http://admin.example.com"));

        assertDoesNotThrow(() -> ProductionSecurityGuard.validateProductionCorsOrigins("https://admin.botshop.vn"));
    }

    @Test
    void securityConfigRejectsWildcardCorsAndDoesNotAcceptQueryStringToken() throws Exception {
        SecurityConfig cfg = new SecurityConfig(null, null, null);
        ReflectionTestUtils.setField(cfg, "allowedOrigins", "*");
        assertThrows(IllegalStateException.class, cfg::corsConfigurationSource);

        ReflectionTestUtils.setField(cfg, "allowedOrigins", "https://admin.botshop.vn, http://localhost:5173");
        UrlBasedCorsConfigurationSource source = cfg.corsConfigurationSource();
        CorsConfiguration cors = source.getCorsConfigurations().get("/**");
        assertNotNull(cors);
        assertEquals(List.of("https://admin.botshop.vn", "http://localhost:5173"), cors.getAllowedOrigins());
        assertNull(cors.getAllowedOriginPatterns());
        assertTrue(Boolean.TRUE.equals(cors.getAllowCredentials()));

        String securityConfigSource = Files.readString(Path.of("src/main/java/com/botshop/config/SecurityConfig.java"));
        assertFalse(securityConfigSource.contains("getParameter(\"token\")"),
                "JWT MUST NOT be read from URL query parameters");

        String appYml = Files.readString(Path.of("src/main/resources/application.yml"));
        assertTrue(appYml.contains("driver-class-name: com.mysql.cj.jdbc.Driver"),
                "MySQL driver class name must be com.mysql.cj.jdbc.Driver");
        assertTrue(appYml.contains("on-profile: prod | production"),
                "Production profile rules must live in tracked application.yml");
        assertTrue(appYml.contains("useSSL=true&requireSSL=true"),
                "Production datasource URL in application.yml must enforce TLS");
    }
}
