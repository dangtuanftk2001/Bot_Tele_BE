package com.botshop.crypto.scanner;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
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

/**
 * Quét lịch sử nhận tiền USDT nội bộ qua Binance Pay bằng Binance API Key (chỉ quyền Enable Reading).
 * Endpoint: GET https://api.binance.com/sapi/v1/pay/transactions
 */
@Slf4j
@Component
public class BinancePayScanner {

    private static final String BINANCE_API_BASE = "https://api.binance.com";

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public BinancePayScanner(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .build();
    }

    public List<IncomingUsdtTx> fetchIncomingTransfers(UsdtPaymentConfig config) {
        if (config == null || !config.isBinanceReady()) {
            return List.of();
        }
        try {
            JsonNode data = fetchPayTransactions(config.getBinanceApiKey(), config.getBinanceApiSecret(), 50);
            if (data == null || !data.isArray()) {
                return List.of();
            }

            List<IncomingUsdtTx> results = new ArrayList<>();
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
                // Chỉ lấy giao dịch NHẬN tiền (amount > 0; chuyển đi trên Binance Pay có dấu âm)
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
                Instant ts = tsMs > 0 ? Instant.ofEpochMilli(tsMs) : Instant.now();
                String note = item.path("note").asText(null);
                results.add(new IncomingUsdtTx("BINANCE_" + uniqueId, UsdtNetwork.BINANCE, amount, ts, note));
            }
            return results;
        } catch (Exception e) {
            log.warn("Lỗi quét lịch sử Binance Pay: {}", e.getMessage());
            return List.of();
        }
    }

    public String testConnection(String apiKey, String apiSecret, String payId) {
        if (payId == null || payId.isBlank()) {
            throw new IllegalArgumentException("Vui lòng nhập Binance Pay ID.");
        }
        if (apiKey == null || apiKey.isBlank() || apiSecret == null || apiSecret.isBlank()) {
            throw new IllegalArgumentException("Vui lòng nhập đầy đủ Binance API Key và Secret Key (quyền Enable Reading).");
        }
        try {
            JsonNode data = fetchPayTransactions(apiKey.trim(), apiSecret.trim(), 5);
            int count = (data != null && data.isArray()) ? data.size() : 0;
            return "Kết nối Binance Pay API thành công (đọc được " + count + " giao dịch gần nhất, Pay ID: " + payId.trim() + ")";
        } catch (Exception e) {
            throw new IllegalStateException("Lỗi kết nối Binance Pay API: " + e.getMessage(), e);
        }
    }

    private JsonNode fetchPayTransactions(String apiKey, String apiSecret, int limit) throws Exception {
        long timestamp = System.currentTimeMillis();
        String query = "limit=" + limit + "&recvWindow=10000&timestamp=" + timestamp;
        String signature = hmacSha256Hex(apiSecret.trim(), query);
        String url = BINANCE_API_BASE + "/sapi/v1/pay/transactions?" + query + "&signature=" + signature;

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
            throw new IllegalStateException("Binance HTTP " + response.statusCode() + ": " + truncate(response.body()));
        }
        JsonNode root = objectMapper.readTree(response.body());
        if (root.has("success") && !root.get("success").asBoolean(true)) {
            throw new IllegalStateException(root.path("message").asText("Binance trả về success=false"));
        }
        return root.get("data");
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

    private static String truncate(String s) {
        if (s == null) return "";
        return s.length() > 180 ? s.substring(0, 180) + "..." : s;
    }
}
