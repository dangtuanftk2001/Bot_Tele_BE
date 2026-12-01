package com.botshop.crypto.scanner;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Quét giao dịch USDT BEP20 (BNB Smart Chain) gửi vào ví cá nhân qua JSON-RPC công khai (miễn phí).
 * Hợp đồng USDT BEP20 chính thức: 0x55d398326f99059fF775485246999027B3197955 (18 decimals).
 */
@Slf4j
@Component
public class Bep20UsdtScanner {

    public static final String USDT_BEP20_CONTRACT = "0x55d398326f99059fF775485246999027B3197955";
    private static final String TRANSFER_EVENT_TOPIC = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef";
    private static final BigDecimal DECIMALS_DIVISOR = BigDecimal.TEN.pow(18);
    private static final long LOOKBACK_BLOCKS = 250L; // ~12.5 phút trên BSC (3s/block), an toàn với giới hạn public RPC

    private static final List<String> FALLBACK_RPCS = List.of(
            "https://bsc-dataseed.binance.org",
            "https://bsc-dataseed1.defibit.io",
            "https://bsc-dataseed1.ninicoin.io",
            "https://bsc-rpc.publicnode.com"
    );

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public Bep20UsdtScanner(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .build();
    }

    public List<IncomingUsdtTx> fetchIncomingTransfers(UsdtPaymentConfig config) {
        if (config == null || !config.isBep20Ready()) {
            return List.of();
        }
        String wallet = normalizeEvmAddress(config.getBep20WalletAddress());
        if (wallet == null) {
            log.warn("BEP20 wallet address không hợp lệ: {}", config.getBep20WalletAddress());
            return List.of();
        }

        List<String> rpcCandidates = buildRpcCandidates(config.getBep20RpcUrl());
        String paddedToTopic = "0x000000000000000000000000" + wallet.substring(2);

        Exception lastError = null;
        for (String rpcUrl : rpcCandidates) {
            try {
                long latestBlock = fetchLatestBlockNumber(rpcUrl);
                long fromBlock = Math.max(0L, latestBlock - LOOKBACK_BLOCKS);

                Map<String, Object> filter = new LinkedHashMap<>();
                filter.put("fromBlock", "0x" + Long.toHexString(fromBlock));
                filter.put("toBlock", "latest");
                filter.put("address", USDT_BEP20_CONTRACT);
                filter.put("topics", Arrays.asList(TRANSFER_EVENT_TOPIC, null, paddedToTopic));

                JsonNode logsNode = callRpc(rpcUrl, "eth_getLogs", List.of(filter));
                if (logsNode == null || !logsNode.isArray()) {
                    return List.of();
                }

                List<IncomingUsdtTx> results = new ArrayList<>();
                Instant now = Instant.now();
                for (JsonNode entry : logsNode) {
                    if (entry.path("removed").asBoolean(false)) {
                        continue;
                    }
                    String txHash = entry.path("transactionHash").asText("");
                    String dataHex = entry.path("data").asText("");
                    if (txHash.isBlank() || dataHex.isBlank()) {
                        continue;
                    }
                    BigDecimal amount = parseEvmUint256ToUsdt(dataHex);
                    if (amount.signum() <= 0) {
                        continue;
                    }
                    // Ước lượng thời điểm giao dịch theo độ chênh block (~3 giây / block trên BSC)
                    long txBlock = parseHexLong(entry.path("blockNumber").asText("0x0"));
                    long blockAge = Math.max(0L, latestBlock - txBlock);
                    Instant approxTime = now.minusSeconds(blockAge * 3L);
                    results.add(new IncomingUsdtTx(txHash.toLowerCase(Locale.ROOT), UsdtNetwork.BEP20, amount, approxTime, null));
                }
                return results;
            } catch (Exception e) {
                lastError = e;
                log.debug("BEP20 RPC {} thất bại, thử fallback tiếp theo: {}", rpcUrl, e.getMessage());
            }
        }
        if (lastError != null) {
            log.warn("Không thể quét BEP20 trên tất cả RPC node: {}", lastError.getMessage());
        }
        return List.of();
    }

    public String testConnection(String rpcUrl, String walletAddress) {
        String normalized = normalizeEvmAddress(walletAddress);
        if (normalized == null) {
            throw new IllegalArgumentException("Địa chỉ ví BEP20 không hợp lệ (phải bắt đầu bằng 0x và dài 42 ký tự).");
        }
        String targetRpc = (rpcUrl != null && !rpcUrl.isBlank()) ? rpcUrl.trim() : FALLBACK_RPCS.get(0);
        try {
            long block = fetchLatestBlockNumber(targetRpc);
            return "Kết nối BSC RPC thành công (Block #" + block + ", ví " + normalized + ")";
        } catch (Exception e) {
            throw new IllegalStateException("Lỗi kết nối BSC RPC (" + targetRpc + "): " + e.getMessage(), e);
        }
    }

    private long fetchLatestBlockNumber(String rpcUrl) throws Exception {
        JsonNode res = callRpc(rpcUrl, "eth_blockNumber", List.of());
        if (res == null || res.isNull()) {
            throw new IllegalStateException("RPC trả về eth_blockNumber rỗng");
        }
        return parseHexLong(res.asText("0x0"));
    }

    private JsonNode callRpc(String rpcUrl, String method, List<Object> params) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", 1);
        body.put("method", method);
        body.put("params", params);

        String json = objectMapper.writeValueAsString(body);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(rpcUrl))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + response.statusCode());
        }
        JsonNode root = objectMapper.readTree(response.body());
        if (root.has("error") && !root.get("error").isNull()) {
            throw new IllegalStateException(root.get("error").path("message").asText(root.get("error").toString()));
        }
        return root.get("result");
    }

    private List<String> buildRpcCandidates(String configuredRpc) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        if (configuredRpc != null && !configuredRpc.isBlank()) {
            set.add(configuredRpc.trim());
        }
        set.addAll(FALLBACK_RPCS);
        return new ArrayList<>(set);
    }

    public static String normalizeEvmAddress(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (!trimmed.matches("^0x[0-9a-f]{40}$")) {
            return null;
        }
        return trimmed;
    }

    static BigDecimal parseEvmUint256ToUsdt(String hexData) {
        String clean = hexData.startsWith("0x") || hexData.startsWith("0X") ? hexData.substring(2) : hexData;
        if (clean.isBlank()) {
            return BigDecimal.ZERO;
        }
        BigInteger raw = new BigInteger(clean, 16);
        return new BigDecimal(raw).divide(DECIMALS_DIVISOR, 6, RoundingMode.DOWN);
    }

    private static long parseHexLong(String hex) {
        if (hex == null || hex.isBlank()) return 0L;
        String clean = hex.startsWith("0x") || hex.startsWith("0X") ? hex.substring(2) : hex;
        return clean.isBlank() ? 0L : Long.parseUnsignedLong(clean, 16);
    }
}
