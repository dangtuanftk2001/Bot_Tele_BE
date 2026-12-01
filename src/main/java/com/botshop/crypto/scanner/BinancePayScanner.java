package com.botshop.crypto.scanner;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Quét lịch sử nhận tiền USDT nội bộ qua Binance Pay bằng Binance API Key (chỉ quyền Enable Reading).
 * - Production Security: kiểm tra /sapi/v1/account/apiRestrictions (cấm bật Withdraw/Trade,
 *   và bắt buộc bật IP Whitelist khi chạy môi trường Production).
 * - Checkpoint: hỗ trợ startTime từ binanceLastScannedTs để phục hồi downtime > 45 phút.
 */
@Slf4j
@Component
public class BinancePayScanner {

    private static final String BINANCE_API_BASE = "https://api.binance.com";
    private static final int MAX_RETRIES = 2;
    private static final long PERMISSION_CHECK_CACHE_TTL_MS = 10 * 60 * 1000L; // 10 phút

    public record BinanceScanResult(List<IncomingUsdtTx> transfers, Long maxTimestampMs) {}

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final boolean requireIpWhitelist;

    private volatile String lastVerifiedKeyFingerprint;
    private volatile long lastVerifiedAtMs = 0L;

    @Autowired
    public BinancePayScanner(
            ObjectMapper objectMapper,
            @Value("${spring.profiles.active:dev}") String activeProfiles,
            @Value("${app.usdt.binance-require-ip-whitelist:}") String requireIpWhitelistOverride
    ) {
        this(objectMapper,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(8))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build(),
                resolveRequireIpWhitelist(activeProfiles, requireIpWhitelistOverride));
    }

    public BinancePayScanner(ObjectMapper objectMapper, HttpClient httpClient) {
        this(objectMapper, httpClient, false);
    }

    public BinancePayScanner(ObjectMapper objectMapper, HttpClient httpClient, boolean requireIpWhitelist) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.requireIpWhitelist = requireIpWhitelist;
    }

    static boolean resolveRequireIpWhitelist(String activeProfiles, String override) {
        if (override != null && !override.isBlank()) {
            return Boolean.parseBoolean(override.trim());
        }
        if (activeProfiles == null) return false;
        for (String p : activeProfiles.split(",")) {
            if ("prod".equalsIgnoreCase(p.trim()) || "production".equalsIgnoreCase(p.trim())) {
                return true;
            }
        }
        return false;
    }

    public List<IncomingUsdtTx> fetchIncomingTransfers(UsdtPaymentConfig config) {
        return scanIncomingTransfers(config).transfers();
    }

    public BinanceScanResult scanIncomingTransfers(UsdtPaymentConfig config) {
        if (config == null || !config.isBinanceReady()) {
            return new BinanceScanResult(List.of(), null);
        }
        try {
            String apiKey = config.getBinanceApiKey().trim();
            String apiSecret = config.getBinanceApiSecret().trim();

            verifyApiKeySafetyCached(apiKey, apiSecret);

            Long startTimeMs = config.getBinanceLastScannedTs() != null && config.getBinanceLastScannedTs() > 60_000L
                    ? config.getBinanceLastScannedTs() - 60_000L
                    : null;
            int limit = startTimeMs != null ? 100 : 50;

            JsonNode data = fetchPayTransactionsWithRetry(apiKey, apiSecret, limit, startTimeMs);
            if (data == null || !data.isArray()) {
                return new BinanceScanResult(List.of(), config.getBinanceLastScannedTs());
            }

            List<IncomingUsdtTx> results = new ArrayList<>();
            long maxSeenTs = config.getBinanceLastScannedTs() != null ? config.getBinanceLastScannedTs() : 0L;

            for (JsonNode item : data) {
                String currency = item.path("currency").asText("");
                if (!"USDT".equalsIgnoreCase(currency)) {
                    continue;
                }
                String rawAmount = item.path("amount").asText("");
                if (rawAmount.isBlank()) {
                    continue;
                }
                BigDecimal amount = new BigDecimal(rawAmount);
                if (amount.signum() <= 0) {
                    continue;
                }
                String orderId = item.path("orderId").asText("");
                String txId = item.path("transactionId").asText("");
                String uniqueId = !orderId.isBlank() ? orderId : txId;
                if (uniqueId.isBlank()) {
                    continue;
                }
                long tsMs = item.path("transactionTime").asLong(0L);
                if (tsMs > maxSeenTs) {
                    maxSeenTs = tsMs;
                }
                Instant ts = tsMs > 0 ? Instant.ofEpochMilli(tsMs) : Instant.now();
                String note = item.path("note").asText(null);
                String eventId = "BINANCE:" + uniqueId;
                results.add(new IncomingUsdtTx(eventId, uniqueId, UsdtNetwork.BINANCE, amount, ts, note));
            }
            return new BinanceScanResult(results, maxSeenTs > 0L ? maxSeenTs : null);
        } catch (Exception e) {
            log.warn("Lỗi quét lịch sử Binance Pay: {}", e.getMessage());
            return new BinanceScanResult(List.of(), null);
        }
    }

    private void verifyApiKeySafetyCached(String apiKey, String apiSecret) throws Exception {
        long now = System.currentTimeMillis();
        String fp = apiKey.length() > 8 ? apiKey.substring(0, 8) : apiKey;
        if (fp.equals(lastVerifiedKeyFingerprint) && (now - lastVerifiedAtMs) < PERMISSION_CHECK_CACHE_TTL_MS) {
            return;
        }
        JsonNode restrictions = callSignedGetWithRetry(apiKey, apiSecret, "/sapi/v1/account/apiRestrictions", "");
        assertReadOnlyPermissions(restrictions, requireIpWhitelist);
        lastVerifiedKeyFingerprint = fp;
        lastVerifiedAtMs = now;
    }

    public String testConnection(String apiKey, String apiSecret, String payId) {
        if (payId == null || payId.isBlank()) {
            throw new IllegalArgumentException("Vui lòng nhập Binance Pay ID.");
        }
        if (apiKey == null || apiKey.isBlank() || apiSecret == null || apiSecret.isBlank()) {
            throw new IllegalArgumentException("Vui lòng nhập đầy đủ Binance API Key và Secret Key (quyền Enable Reading).");
        }
        String cleanKey = apiKey.trim();
        String cleanSecret = apiSecret.trim();

        try {
            JsonNode restrictions = callSignedGetWithRetry(cleanKey, cleanSecret, "/sapi/v1/account/apiRestrictions", "");
            assertReadOnlyPermissions(restrictions, requireIpWhitelist);

            boolean ipRestricted = restrictions != null && restrictions.path("ipRestrict").asBoolean(false);
            String ipNote = ipRestricted ? "IP Whitelist: BẬT" : "IP Whitelist: CHƯA BẬT (chỉ cho phép ở môi trường Dev)";

            JsonNode data = fetchPayTransactionsWithRetry(cleanKey, cleanSecret, 5, null);
            int count = (data != null && data.isArray()) ? data.size() : 0;
            return "Kết nối Binance Pay thành công (" + ipNote + ", Read-Only OK, đọc được "
                    + count + " giao dịch gần nhất, Pay ID: " + payId.trim() + ")";
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Lỗi kết nối Binance Pay API: " + e.getMessage(), e);
        }
    }

    static void assertReadOnlyPermissions(JsonNode restrictions) {
        assertReadOnlyPermissions(restrictions, false);
    }

    static void assertReadOnlyPermissions(JsonNode restrictions, boolean enforceIpWhitelist) {
        if (restrictions == null || restrictions.isNull() || restrictions.isMissingNode()) {
            throw new IllegalStateException("Không đọc được thông tin phân quyền Binance API Key (apiRestrictions).");
        }
        if (restrictions.has("enableReading") && !restrictions.path("enableReading").asBoolean(true)) {
            throw new IllegalStateException("Binance API Key chưa bật quyền Enable Reading.");
        }
        List<String> dangerous = new ArrayList<>();
        if (restrictions.path("enableWithdrawals").asBoolean(false)) dangerous.add("Withdrawals");
        if (restrictions.path("enableInternalTransfer").asBoolean(false)) dangerous.add("Internal Transfer");
        if (restrictions.path("enableSpotAndMarginTrading").asBoolean(false)) dangerous.add("Spot/Margin Trading");
        if (restrictions.path("enableFutures").asBoolean(false)) dangerous.add("Futures");
        if (restrictions.path("enableMargin").asBoolean(false)) dangerous.add("Margin Loan");
        if (restrictions.path("permitsUniversalTransfer").asBoolean(false)) dangerous.add("Universal Transfer");
        if (!dangerous.isEmpty()) {
            throw new IllegalStateException(
                    "CẢNH BÁO BẢO MẬT: Binance API Key đang bật quyền nguy hiểm (" + String.join(", ", dangerous)
                            + "). Vui lòng tắt hết và CHỈ bật duy nhất quyền Enable Reading!");
        }
        if (enforceIpWhitelist && !restrictions.path("ipRestrict").asBoolean(false)) {
            throw new IllegalStateException(
                    "BẢO MẬT PRODUCTION: Binance API Key bắt buộc phải bật giới hạn IP (Restrict access to trusted IPs only) khi chạy Production!");
        }
    }

    private JsonNode fetchPayTransactionsWithRetry(String apiKey, String apiSecret, int limit, Long startTimeMs) throws Exception {
        String params = "limit=" + limit + (startTimeMs != null && startTimeMs > 0L ? "&startTime=" + startTimeMs : "");
        JsonNode root = callSignedGetWithRetry(apiKey, apiSecret, "/sapi/v1/pay/transactions", params);
        if (root.has("success") && !root.get("success").asBoolean(true)) {
            throw new IllegalStateException(root.path("message").asText("Binance trả về success=false"));
        }
        return root.get("data");
    }

    private JsonNode callSignedGetWithRetry(String apiKey, String apiSecret, String path, String extraParams) throws Exception {
        Exception lastErr = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                return callSignedGet(apiKey, apiSecret, path, extraParams);
            } catch (Exception e) {
                lastErr = e;
                String msg = e.getMessage() != null ? e.getMessage().toLowerCase(Locale.ROOT) : "";
                if (msg.contains("http 451") || msg.contains("bảo mật")) {
                    throw e;
                }
                if (attempt < MAX_RETRIES) {
                    try {
                        Thread.sleep(300L * (attempt + 1));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        }
        throw lastErr;
    }

    private JsonNode callSignedGet(String apiKey, String apiSecret, String path, String extraParams) throws Exception {
        long timestamp = System.currentTimeMillis();
        String baseQuery = (extraParams != null && !extraParams.isBlank())
                ? extraParams + "&recvWindow=10000&timestamp=" + timestamp
                : "recvWindow=10000&timestamp=" + timestamp;
        String signature = hmacSha256Hex(apiSecret.trim(), baseQuery);
        String url = BINANCE_API_BASE + path + "?" + baseQuery + "&signature=" + signature;

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("X-MBX-APIKEY", apiKey.trim())
                .header("Accept", "application/json")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 451) {
            throw new IllegalStateException("Binance chặn IP khu vực (HTTP 451). Kiểm tra Region Render phải là Singapore.");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Binance API lỗi HTTP " + response.statusCode());
        }
        return objectMapper.readTree(response.body());
    }

    static String hmacSha256Hex(String secret, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(raw.length * 2);
        for (byte b : raw) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
