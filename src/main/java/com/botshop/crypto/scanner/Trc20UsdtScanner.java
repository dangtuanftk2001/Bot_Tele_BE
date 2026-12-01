package com.botshop.crypto.scanner;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Quét giao dịch USDT TRC20 (mạng TRON) gửi vào ví cá nhân qua TronGrid API.
 * - Finality: only_confirmed=true (chỉ đọc block đã solidified >= 19 SR trên TRON).
 * - Multi-Transfer: định danh duy nhất TRC20:{txId}:{eventIdx} cho giao dịch batch.
 * - Checkpoint & Pagination: hỗ trợ min_timestamp + phân trang meta.links.next tối đa MAX_PAGES_PER_CYCLE trang/chu kỳ.
 */
@Slf4j
@Component
public class Trc20UsdtScanner {

    public static final String USDT_TRC20_CONTRACT = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t";
    private static final String TRONGRID_BASE = "https://api.trongrid.io";
    private static final int USDT_DECIMALS = 6;
    private static final int MAX_RETRIES = 2;
    private static final int MAX_PAGES_PER_CYCLE = 5;
    private static final int DEFAULT_PAGE_LIMIT = 100;
    private static final long INITIAL_BOOTSTRAP_LOOKBACK_MS = 15 * 60 * 1000L;

    public record Trc20ScanResult(List<IncomingUsdtTx> transfers, Long maxTimestampMs, boolean success) {
        public Trc20ScanResult(List<IncomingUsdtTx> transfers, Long maxTimestampMs) {
            this(transfers, maxTimestampMs, maxTimestampMs != null);
        }
    }

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public Trc20UsdtScanner(ObjectMapper objectMapper) {
        this(objectMapper,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(8))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build());
    }

    public Trc20UsdtScanner(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    public List<IncomingUsdtTx> fetchIncomingTransfers(UsdtPaymentConfig config) {
        return scanIncomingTransfers(config).transfers();
    }

    public Trc20ScanResult scanIncomingTransfers(UsdtPaymentConfig config) {
        return scanIncomingTransfers(config, null);
    }

    public Trc20ScanResult scanIncomingTransfers(UsdtPaymentConfig config, Instant earliestCreatedAt) {
        if (config == null || !config.isTrc20Ready()) {
            return new Trc20ScanResult(List.of(), null);
        }
        String wallet = normalizeTronAddress(config.getTrc20WalletAddress());
        if (wallet == null) {
            log.warn("TRC20 wallet address không hợp lệ");
            return new Trc20ScanResult(List.of(), null);
        }

        try {
            long minTs = resolveMinTimestamp(config.getTrc20LastScannedTs(), earliestCreatedAt);
            String initialUrl = buildTrc20Url(wallet, DEFAULT_PAGE_LIMIT, minTs);

            List<JsonNode> rawItems = new ArrayList<>();
            String nextUrl = initialUrl;
            int page = 0;
            while (nextUrl != null && page < MAX_PAGES_PER_CYCLE) {
                page++;
                JsonNode root = fetchTrc20PageWithRetry(nextUrl, config.getTrongridApiKey());
                JsonNode data = root.get("data");
                if (data == null || !data.isArray() || data.isEmpty()) {
                    break;
                }
                for (JsonNode item : data) {
                    rawItems.add(item);
                }
                String candidateNext = root.path("meta").path("links").path("next").asText("");
                nextUrl = (!candidateNext.isBlank() && candidateNext.startsWith(TRONGRID_BASE + "/"))
                        ? candidateNext
                        : null;
            }

            if (rawItems.isEmpty()) {
                return new Trc20ScanResult(List.of(), config.getTrc20LastScannedTs(), true);
            }

            Map<String, IncomingUsdtTx> deduped = new LinkedHashMap<>();
            Map<String, Integer> perTxOrdinal = new HashMap<>();
            long maxSeenTs = config.getTrc20LastScannedTs() != null ? config.getTrc20LastScannedTs() : 0L;

            // Duyệt từ cũ -> mới để thứ tự ordinal ổn định trong cùng 1 transaction_id
            for (int i = rawItems.size() - 1; i >= 0; i--) {
                JsonNode item = rawItems.get(i);
                String txId = item.path("transaction_id").asText("").trim();
                String toAddr = item.path("to").asText("");
                String rawVal = item.path("value").asText("");
                String type = item.path("type").asText("");
                long blockTs = item.path("block_timestamp").asLong(0L);

                if (blockTs > maxSeenTs) {
                    maxSeenTs = blockTs;
                }
                if (txId.isBlank() || rawVal.isBlank() || !wallet.equals(toAddr)) {
                    continue;
                }
                if (!type.isBlank() && !"Transfer".equalsIgnoreCase(type)) {
                    continue;
                }
                JsonNode tokenInfo = item.path("token_info");
                if (!tokenInfo.isMissingNode() && !tokenInfo.isNull()) {
                    String tokenContract = tokenInfo.path("address").asText("");
                    int decimals = tokenInfo.path("decimals").asInt(USDT_DECIMALS);
                    if (!tokenContract.isBlank() && !USDT_TRC20_CONTRACT.equals(tokenContract)) {
                        continue;
                    }
                    if (decimals != USDT_DECIMALS) {
                        continue;
                    }
                }
                if (blockTs <= 0L) {
                    continue;
                }

                BigDecimal amount = new BigDecimal(rawVal).movePointLeft(USDT_DECIMALS).stripTrailingZeros();
                if (amount.signum() <= 0) {
                    continue;
                }
                int ordinal = item.hasNonNull("event_index")
                        ? item.path("event_index").asInt(0)
                        : perTxOrdinal.merge(txId, 0, (oldVal, init) -> oldVal + 1);
                String eventId = "TRC20:" + txId + ":" + ordinal;
                Instant ts = Instant.ofEpochMilli(blockTs);
                deduped.putIfAbsent(eventId, new IncomingUsdtTx(eventId, txId, UsdtNetwork.TRC20, amount, ts, null, null));
            }
            return new Trc20ScanResult(new ArrayList<>(deduped.values()), maxSeenTs > 0L ? maxSeenTs : null, true);
        } catch (Exception e) {
            log.warn("Lỗi quét USDT TRC20 (TronGrid, giữ nguyên checkpoint): {}", e.getMessage());
            return new Trc20ScanResult(List.of(), null, false);
        }
    }

    private long resolveMinTimestamp(Long checkpointTsMs, Instant earliestCreatedAt) {
        if (checkpointTsMs != null && checkpointTsMs > 60_000L) {
            return checkpointTsMs - 60_000L;
        }
        if (earliestCreatedAt != null) {
            return Math.max(0L, earliestCreatedAt.toEpochMilli() - 180_000L);
        }
        return Math.max(0L, System.currentTimeMillis() - INITIAL_BOOTSTRAP_LOOKBACK_MS);
    }

    public String testConnection(String walletAddress, String apiKey) {
        String normalized = normalizeTronAddress(walletAddress);
        if (normalized == null) {
            throw new IllegalArgumentException("Địa chỉ ví TRON (TRC20) không hợp lệ (phải bắt đầu bằng T và dài 34 ký tự).");
        }
        try {
            JsonNode root = fetchTrc20PageWithRetry(buildTrc20Url(normalized, 5, null), apiKey);
            JsonNode data = root.get("data");
            int count = (data != null && data.isArray()) ? data.size() : 0;
            return "Kết nối TronGrid thành công (Finality only_confirmed=true, đọc được "
                    + count + " giao dịch USDT TRC20 gần nhất của ví " + normalized + ")";
        } catch (Exception e) {
            throw new IllegalStateException("Lỗi kết nối TronGrid: " + e.getMessage(), e);
        }
    }

    private JsonNode fetchTrc20PageWithRetry(String fullUrl, String apiKey) throws Exception {
        Exception lastErr = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                return fetchTrc20Page(fullUrl, apiKey);
            } catch (Exception e) {
                lastErr = e;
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

    private String buildTrc20Url(String wallet, int limit, Long minTimestampMs) {
        StringBuilder urlBuilder = new StringBuilder(TRONGRID_BASE)
                .append("/v1/accounts/")
                .append(URLEncoder.encode(wallet, StandardCharsets.UTF_8))
                .append("/transactions/trc20?only_confirmed=true&only_to=true&limit=").append(limit)
                .append("&contract_address=").append(USDT_TRC20_CONTRACT);
        if (minTimestampMs != null && minTimestampMs > 0L) {
            urlBuilder.append("&min_timestamp=").append(minTimestampMs);
        }
        return urlBuilder.toString();
    }

    private JsonNode fetchTrc20Page(String fullUrl, String apiKey) throws Exception {
        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                .uri(URI.create(fullUrl))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET();

        if (apiKey != null && !apiKey.isBlank()) {
            reqBuilder.header("TRON-PRO-API-KEY", apiKey.trim());
        }

        HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("TronGrid HTTP " + response.statusCode());
        }
        JsonNode root = objectMapper.readTree(response.body());
        if (root.has("success") && !root.get("success").asBoolean(true)) {
            throw new IllegalStateException(root.path("error").asText("TronGrid trả về success=false"));
        }
        return root;
    }

    public static String normalizeTronAddress(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (!trimmed.matches("^T[1-9A-HJ-NP-Za-km-z]{33}$")) {
            return null;
        }
        return trimmed;
    }
}
