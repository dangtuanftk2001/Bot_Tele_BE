package com.botshop.crypto.scanner;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Quét giao dịch USDT TRC20 (mạng TRON) gửi vào ví cá nhân qua TronGrid API (miễn phí).
 * Hợp đồng USDT TRC20 chính thức: TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t (6 decimals).
 */
@Slf4j
@Component
public class Trc20UsdtScanner {

    public static final String USDT_TRC20_CONTRACT = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t";
    private static final String TRONGRID_BASE = "https://api.trongrid.io";
    private static final BigDecimal DECIMALS_DIVISOR = BigDecimal.TEN.pow(6);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public Trc20UsdtScanner(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .build();
    }

    public List<IncomingUsdtTx> fetchIncomingTransfers(UsdtPaymentConfig config) {
        if (config == null || !config.isTrc20Ready()) {
            return List.of();
        }
        String wallet = normalizeTronAddress(config.getTrc20WalletAddress());
        if (wallet == null) {
            log.warn("TRC20 wallet address không hợp lệ: {}", config.getTrc20WalletAddress());
            return List.of();
        }

        try {
            JsonNode data = fetchTrc20Json(wallet, config.getTrongridApiKey(), 30);
            if (data == null || !data.isArray()) {
                return List.of();
            }

            List<IncomingUsdtTx> results = new ArrayList<>();
            for (JsonNode item : data) {
                String txId = item.path("transaction_id").asText("");
                String toAddr = item.path("to").asText("");
                String rawVal = item.path("value").asText("");
                long blockTs = item.path("block_timestamp").asLong(0L);

                if (txId.isBlank() || rawVal.isBlank() || !wallet.equalsIgnoreCase(toAddr)) {
                    continue;
                }
                BigDecimal amount = new BigDecimal(rawVal).divide(DECIMALS_DIVISOR, 6, RoundingMode.DOWN);
                if (amount.signum() <= 0) {
                    continue;
                }
                Instant ts = blockTs > 0 ? Instant.ofEpochMilli(blockTs) : Instant.now();
                results.add(new IncomingUsdtTx(txId.trim(), UsdtNetwork.TRC20, amount, ts, null));
            }
            return results;
        } catch (Exception e) {
            log.warn("Lỗi quét USDT TRC20 (TronGrid): {}", e.getMessage());
            return List.of();
        }
    }

    public String testConnection(String walletAddress, String apiKey) {
        String normalized = normalizeTronAddress(walletAddress);
        if (normalized == null) {
            throw new IllegalArgumentException("Địa chỉ ví TRON (TRC20) không hợp lệ (phải bắt đầu bằng T và dài 34 ký tự).");
        }
        try {
            JsonNode data = fetchTrc20Json(normalized, apiKey, 5);
            int count = (data != null && data.isArray()) ? data.size() : 0;
            return "Kết nối TronGrid thành công (đọc được " + count + " giao dịch USDT TRC20 gần nhất của ví " + normalized + ")";
        } catch (Exception e) {
            throw new IllegalStateException("Lỗi kết nối TronGrid: " + e.getMessage(), e);
        }
    }

    private JsonNode fetchTrc20Json(String wallet, String apiKey, int limit) throws Exception {
        String url = TRONGRID_BASE + "/v1/accounts/"
                + URLEncoder.encode(wallet, StandardCharsets.UTF_8)
                + "/transactions/trc20?only_confirmed=true&only_to=true&limit=" + limit
                + "&contract_address=" + USDT_TRC20_CONTRACT;

        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET();

        if (apiKey != null && !apiKey.isBlank()) {
            reqBuilder.header("TRON-PRO-API-KEY", apiKey.trim());
        }

        HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("TronGrid HTTP " + response.statusCode() + ": " + truncate(response.body()));
        }
        JsonNode root = objectMapper.readTree(response.body());
        if (root.has("success") && !root.get("success").asBoolean(true)) {
            throw new IllegalStateException(root.path("error").asText("TronGrid trả về success=false"));
        }
        return root.get("data");
    }

    public static String normalizeTronAddress(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (!trimmed.matches("^T[1-9A-HJ-NP-Za-km-z]{33}$")) {
            return null;
        }
        return trimmed;
    }

    private static String truncate(String s) {
        if (s == null) return "";
        return s.length() > 160 ? s.substring(0, 160) + "..." : s;
    }
}
