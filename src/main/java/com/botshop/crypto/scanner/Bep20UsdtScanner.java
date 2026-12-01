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

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Quét giao dịch USDT BEP20 (BNB Smart Chain) gửi vào ví cá nhân qua JSON-RPC.
 * - Finality: chờ tối thiểu 15 block confirmations (~45s) chống chain reorg.
 * - Timestamp: đọc timestamp thực tế từ block header (eth_getBlockByNumber).
 * - Receipt safety: phân biệt rõ REVERTED (status=0x0) với lỗi RPC/timeout (ném exception để không bỏ sót hay đẩy checkpoint vượt quá).
 * - Batch & Pagination: giới hạn mỗi chu kỳ tối đa 450 blocks (10 chunks x 45 blocks).
 * - Multi-Transfer: định danh duy nhất BEP20:{txHash}:{logIndex}.
 * - SSRF Defense-in-Depth: HTTPS allowlist + Redirect.NEVER + kiểm tra toàn bộ DNS IP chống DNS rebinding.
 */
@Slf4j
@Component
public class Bep20UsdtScanner {

    public static final String USDT_BEP20_CONTRACT = "0x55d398326f99059fF775485246999027B3197955";
    public static final String TRANSFER_EVENT_TOPIC = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef";
    public static final String DEFAULT_BSC_RPC_URL = "https://bsc-rpc.publicnode.com";
    public static final long MIN_CONFIRMATIONS = 15L;
    private static final long DEFAULT_LOOKBACK_BLOCKS = 90L;      // ~4.5 phút khi chưa có checkpoint
    private static final long MAX_LOOKBACK_BLOCKS = 15_000L;      // ~12.5 giờ phục hồi downtime dài (phân trang qua các chu kỳ)
    public static final long CHUNK_SIZE_BLOCKS = 45L;             // Tương thích giới hạn <=50 blocks/call
    public static final long MAX_BLOCKS_PER_CYCLE = 450L;         // Tối đa 10 chunks/chu kỳ quét để phân trang an toàn
    private static final int MAX_RETRIES_PER_NODE = 2;

    private static final List<String> KEYLESS_FALLBACK_RPCS = List.of(
            DEFAULT_BSC_RPC_URL,
            "https://1rpc.io/bnb",
            "https://bsc.drpc.org"
    );

    private static final List<String> ALLOWED_RPC_HOST_SUFFIXES = List.of(
            "binance.org",
            "defibit.io",
            "ninicoin.io",
            "publicnode.com",
            "ankr.com",
            "nodereal.io",
            "quicknode.pro",
            "alchemy.com",
            "infura.io",
            "llamarpc.com",
            "1rpc.io",
            "chainstack.com",
            "blastapi.io",
            "drpc.org"
    );

    public enum ReceiptCheckStatus {
        CONFIRMED,
        REVERTED,
        UNCONFIRMED_OR_MISSING
    }

    public record Bep20ScanResult(List<IncomingUsdtTx> transfers, Long lastSafeBlock, boolean success) {
        public Bep20ScanResult(List<IncomingUsdtTx> transfers, Long lastSafeBlock) {
            this(transfers, lastSafeBlock, lastSafeBlock != null);
        }
    }

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final boolean enforceDnsResolutionCheck;
    private final List<String> configuredFallbackRpcs;

    @Autowired
    public Bep20UsdtScanner(
            ObjectMapper objectMapper,
            @Value("${app.usdt.bep20-fallback-rpcs:}") String fallbackRpcsCsv
    ) {
        this(objectMapper,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(8))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build(),
                true,
                parseConfiguredFallbacks(fallbackRpcsCsv));
    }

    public Bep20UsdtScanner(ObjectMapper objectMapper, HttpClient httpClient) {
        this(objectMapper, httpClient, false, List.of());
    }

    public Bep20UsdtScanner(ObjectMapper objectMapper, HttpClient httpClient, boolean enforceDnsResolutionCheck) {
        this(objectMapper, httpClient, enforceDnsResolutionCheck, List.of());
    }

    public Bep20UsdtScanner(
            ObjectMapper objectMapper,
            HttpClient httpClient,
            boolean enforceDnsResolutionCheck,
            List<String> configuredFallbackRpcs
    ) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.enforceDnsResolutionCheck = enforceDnsResolutionCheck;
        this.configuredFallbackRpcs = configuredFallbackRpcs != null ? configuredFallbackRpcs : List.of();
    }

    private static List<String> parseConfiguredFallbacks(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        List<String> valid = new ArrayList<>();
        for (String item : csv.split(",")) {
            String trimmed = item.trim();
            if (trimmed.isEmpty()) continue;
            try {
                valid.add(validateRpcUrl(trimmed));
            } catch (IllegalArgumentException e) {
                log.warn("Bỏ qua fallback BEP20 RPC không hợp lệ: {}", e.getMessage());
            }
        }
        return valid;
    }

    public List<IncomingUsdtTx> fetchIncomingTransfers(UsdtPaymentConfig config) {
        return scanIncomingTransfers(config, null).transfers();
    }

    public List<IncomingUsdtTx> fetchIncomingTransfers(UsdtPaymentConfig config, Instant earliestPendingCreatedAt) {
        return scanIncomingTransfers(config, earliestPendingCreatedAt).transfers();
    }

    public Bep20ScanResult scanIncomingTransfers(UsdtPaymentConfig config, Instant earliestPendingCreatedAt) {
        if (config == null || !config.isBep20Ready()) {
            return new Bep20ScanResult(List.of(), null);
        }
        String wallet = normalizeEvmAddress(config.getBep20WalletAddress());
        if (wallet == null) {
            log.warn("BEP20 wallet address không hợp lệ");
            return new Bep20ScanResult(List.of(), null);
        }

        List<String> rpcCandidates = buildRpcCandidates(config.getBep20RpcUrl());
        String paddedToTopic = "0x000000000000000000000000" + wallet.substring(2);

        Exception lastError = null;
        for (String rpcUrl : rpcCandidates) {
            try {
                long latestBlock = fetchLatestBlockNumber(rpcUrl);
                if (latestBlock <= MIN_CONFIRMATIONS) {
                    return new Bep20ScanResult(List.of(), null);
                }
                long safeToBlock = latestBlock - MIN_CONFIRMATIONS;
                long startBlock = resolveStartBlock(safeToBlock, config.getBep20LastScannedBlock(), earliestPendingCreatedAt);
                long cycleEndBlock = Math.min(safeToBlock, startBlock + MAX_BLOCKS_PER_CYCLE - 1L);

                Map<String, IncomingUsdtTx> deduped = new LinkedHashMap<>();
                Map<String, ReceiptCheckStatus> receiptCache = new HashMap<>();
                Map<Long, Instant> blockTimestampCache = new HashMap<>();
                Long blockedAtBlock = null;

                for (long chunkFrom = startBlock; chunkFrom <= cycleEndBlock; chunkFrom += CHUNK_SIZE_BLOCKS) {
                    long chunkTo = Math.min(cycleEndBlock, chunkFrom + CHUNK_SIZE_BLOCKS - 1);
                    Map<String, Object> filter = new LinkedHashMap<>();
                    filter.put("fromBlock", "0x" + Long.toHexString(chunkFrom));
                    filter.put("toBlock", "0x" + Long.toHexString(chunkTo));
                    filter.put("address", USDT_BEP20_CONTRACT);
                    filter.put("topics", Arrays.asList(TRANSFER_EVENT_TOPIC, null, paddedToTopic));

                    JsonNode logsNode = callRpcWithRetry(rpcUrl, "eth_getLogs", List.of(filter));
                    if (logsNode == null || !logsNode.isArray()) {
                        continue;
                    }

                    int fallbackIdx = 0;
                    for (JsonNode entry : logsNode) {
                        if (entry.path("removed").asBoolean(false)) {
                            continue;
                        }
                        if (!USDT_BEP20_CONTRACT.equalsIgnoreCase(entry.path("address").asText(""))) {
                            continue;
                        }
                        JsonNode topics = entry.path("topics");
                        if (!topics.isArray() || topics.size() < 3
                                || !TRANSFER_EVENT_TOPIC.equalsIgnoreCase(topics.get(0).asText(""))
                                || !paddedToTopic.equalsIgnoreCase(topics.get(2).asText(""))) {
                            continue;
                        }
                        String txHash = entry.path("transactionHash").asText("");
                        String dataHex = entry.path("data").asText("");
                        if (txHash.isBlank() || dataHex.isBlank()) {
                            continue;
                        }
                        long txBlock = parseHexLong(entry.path("blockNumber").asText("0x0"));
                        if (txBlock <= 0L || txBlock > safeToBlock) {
                            continue; // Chưa đủ 15 confirmations
                        }
                        BigDecimal amount = parseEvmUint256ToUsdt(dataHex);
                        if (amount.signum() <= 0) {
                            continue;
                        }

                        String normalizedHash = txHash.toLowerCase(Locale.ROOT);
                        ReceiptCheckStatus receiptStatus = receiptCache.get(normalizedHash);
                        if (receiptStatus == null) {
                            // Ngoại lệ RPC/timeout được ném ra ngoài để fallback node khác, KHÔNG coi như revert!
                            receiptStatus = verifyTransactionReceiptStatus(rpcUrl, normalizedHash, safeToBlock);
                            receiptCache.put(normalizedHash, receiptStatus);
                        }

                        if (receiptStatus == ReceiptCheckStatus.REVERTED) {
                            log.warn("Bỏ qua giao dịch BEP20 bị revert (status!=0x1): txHash={}", normalizedHash);
                            continue;
                        }
                        if (receiptStatus == ReceiptCheckStatus.UNCONFIRMED_OR_MISSING) {
                            log.warn("Receipt BEP20 chưa sẵn sàng hoặc block > safeToBlock tại block={}, giữ checkpoint trước block này: txHash={}",
                                    txBlock, normalizedHash);
                            blockedAtBlock = blockedAtBlock == null ? txBlock : Math.min(blockedAtBlock, txBlock);
                            continue;
                        }

                        Instant blockTimestamp = blockTimestampCache.get(txBlock);
                        if (blockTimestamp == null) {
                            blockTimestamp = fetchBlockTimestamp(rpcUrl, txBlock);
                            blockTimestampCache.put(txBlock, blockTimestamp);
                        }

                        String logIndexHex = entry.path("logIndex").asText("");
                        long logIndex = !logIndexHex.isBlank() ? parseHexLong(logIndexHex) : fallbackIdx++;
                        String eventId = "BEP20:" + normalizedHash + ":" + logIndex;

                        deduped.putIfAbsent(eventId,
                                new IncomingUsdtTx(eventId, normalizedHash, UsdtNetwork.BEP20, amount, blockTimestamp, null, txBlock));
                    }
                    if (blockedAtBlock != null) {
                        break;
                    }
                }

                long effectiveCheckpoint = blockedAtBlock != null
                        ? Math.max(startBlock - 1L, blockedAtBlock - 1L)
                        : cycleEndBlock;
                // Không đẩy ngược checkpoint xuống dưới block chưa an toàn nếu đã bị chặn ngay từ đầu
                List<IncomingUsdtTx> safeTransfers = deduped.values().stream()
                        .filter(tx -> tx.blockNumber() == null || tx.blockNumber() <= effectiveCheckpoint)
                        .toList();
                Long returnedCheckpoint = effectiveCheckpoint >= startBlock ? effectiveCheckpoint : null;
                return new Bep20ScanResult(safeTransfers, returnedCheckpoint, true);
            } catch (Exception e) {
                lastError = e;
                log.debug("BEP20 RPC {} thất bại, chuyển node dự phòng: {}", rpcUrl, e.getMessage());
            }
        }
        if (lastError != null) {
            log.warn("Không thể quét BEP20 trên tất cả RPC node (giữ nguyên checkpoint): {}", lastError.getMessage());
        }
        return new Bep20ScanResult(List.of(), null, false);
    }

    private long resolveStartBlock(long safeToBlock, Long checkpointBlock, Instant earliestPendingCreatedAt) {
        if (checkpointBlock != null && checkpointBlock > 0L) {
            // Lùi lại 5 block overlap để an toàn tuyệt đối giữa các lần quét, nhưng giới hạn tối đa MAX_LOOKBACK_BLOCKS
            long fromCheckpoint = Math.max(0L, checkpointBlock - 5L);
            long minAllowed = Math.max(0L, safeToBlock - MAX_LOOKBACK_BLOCKS);
            return Math.min(safeToBlock, Math.max(minAllowed, fromCheckpoint));
        }
        long timeBasedLookback = earliestPendingCreatedAt != null
                ? computeLookbackBlocks(earliestPendingCreatedAt)
                : DEFAULT_LOOKBACK_BLOCKS;
        return Math.max(0L, safeToBlock - timeBasedLookback);
    }

    public String testConnection(String rpcUrl, String walletAddress) {
        String normalized = normalizeEvmAddress(walletAddress);
        if (normalized == null) {
            throw new IllegalArgumentException("Địa chỉ ví BEP20 không hợp lệ (phải bắt đầu bằng 0x và dài 42 ký tự).");
        }
        String targetRpc = (rpcUrl != null && !rpcUrl.isBlank()
                && !"https://bsc-dataseed.binance.org".equalsIgnoreCase(rpcUrl.trim()))
                ? validateRpcUrl(rpcUrl.trim())
                : DEFAULT_BSC_RPC_URL;
        try {
            long block = fetchLatestBlockNumber(targetRpc);
            long from = Math.max(0L, block - 5L);
            Map<String, Object> probeFilter = new LinkedHashMap<>();
            probeFilter.put("fromBlock", "0x" + Long.toHexString(from));
            probeFilter.put("toBlock", "0x" + Long.toHexString(block));
            probeFilter.put("address", USDT_BEP20_CONTRACT);
            probeFilter.put("topics", Arrays.asList(TRANSFER_EVENT_TOPIC, null, "0x000000000000000000000000" + normalized.substring(2)));
            callRpcWithRetry(targetRpc, "eth_getLogs", List.of(probeFilter));

            // Đọc block mới nhất để lấy timestamp thực + 1 txHash thực kiểm tra eth_getTransactionReceipt
            // (tránh gửi 0x000...000 vốn bị một số node như PublicNode coi là archive request)
            JsonNode latestBlockNode = callRpcWithRetry(targetRpc, "eth_getBlockByNumber", List.of("latest", false));
            if (latestBlockNode == null || latestBlockNode.path("timestamp").asText("").isBlank()) {
                throw new IllegalStateException("RPC không trả về thông tin block/timestamp từ eth_getBlockByNumber.");
            }
            JsonNode txsNode = latestBlockNode.path("transactions");
            if (txsNode.isArray() && !txsNode.isEmpty()) {
                String sampleTx = txsNode.get(0).asText("");
                if (!sampleTx.isBlank()) {
                    callRpcWithRetry(targetRpc, "eth_getTransactionReceipt", List.of(sampleTx));
                }
            }

            return "Kết nối BSC RPC thành công (Block #" + block
                    + ", Finality 15 blocks, hỗ trợ eth_getLogs, eth_getBlockByNumber & eth_getTransactionReceipt, ví " + normalized + ")";
        } catch (Exception e) {
            throw new IllegalStateException("Lỗi kết nối BSC RPC (" + targetRpc + "): " + e.getMessage(), e);
        }
    }

    ReceiptCheckStatus verifyTransactionReceiptStatus(String rpcUrl, String txHash, long safeToBlock) throws Exception {
        JsonNode receipt = callRpcWithRetry(rpcUrl, "eth_getTransactionReceipt", List.of(txHash));
        if (receipt == null || receipt.isNull() || receipt.isMissingNode()) {
            return ReceiptCheckStatus.UNCONFIRMED_OR_MISSING;
        }
        String statusHex = receipt.path("status").asText("");
        if (!"0x1".equalsIgnoreCase(statusHex)) {
            return ReceiptCheckStatus.REVERTED;
        }
        String blockHex = receipt.path("blockNumber").asText("");
        if (!blockHex.isBlank() && parseHexLong(blockHex) > safeToBlock) {
            return ReceiptCheckStatus.UNCONFIRMED_OR_MISSING;
        }
        return ReceiptCheckStatus.CONFIRMED;
    }

    Instant fetchBlockTimestamp(String rpcUrl, long blockNumber) throws Exception {
        String hexBlock = "0x" + Long.toHexString(blockNumber);
        JsonNode blockNode = callRpcWithRetry(rpcUrl, "eth_getBlockByNumber", List.of(hexBlock, false));
        if (blockNode == null || blockNode.isNull() || blockNode.isMissingNode()) {
            throw new IllegalStateException("RPC không trả về block header cho block #" + blockNumber);
        }
        String tsHex = blockNode.path("timestamp").asText("");
        if (tsHex.isBlank()) {
            throw new IllegalStateException("Block #" + blockNumber + " thiếu trường timestamp");
        }
        long epochSeconds = parseHexLong(tsHex);
        if (epochSeconds <= 0L) {
            throw new IllegalStateException("Timestamp không hợp lệ tại block #" + blockNumber);
        }
        return Instant.ofEpochSecond(epochSeconds);
    }

    private long fetchLatestBlockNumber(String rpcUrl) throws Exception {
        JsonNode res = callRpcWithRetry(rpcUrl, "eth_blockNumber", List.of());
        if (res == null || res.isNull()) {
            throw new IllegalStateException("RPC trả về eth_blockNumber rỗng");
        }
        return parseHexLong(res.asText("0x0"));
    }

    private JsonNode callRpcWithRetry(String rpcUrl, String method, List<Object> params) throws Exception {
        Exception lastErr = null;
        for (int attempt = 0; attempt <= MAX_RETRIES_PER_NODE; attempt++) {
            try {
                return callRpc(rpcUrl, method, params);
            } catch (SecurityException se) {
                throw se; // Không retry lỗi chặn SSRF/DNS rebinding
            } catch (Exception e) {
                lastErr = e;
                if (attempt < MAX_RETRIES_PER_NODE) {
                    try {
                        Thread.sleep(250L * (attempt + 1));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        }
        throw lastErr;
    }

    private JsonNode callRpc(String rpcUrl, String method, List<Object> params) throws Exception {
        URI uri = URI.create(rpcUrl);
        if (enforceDnsResolutionCheck) {
            assertPublicDnsResolution(uri.getHost());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", 1);
        body.put("method", method);
        body.put("params", params);

        String json = objectMapper.writeValueAsString(body);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(uri)
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("User-Agent", "BotShop-USDT-Scanner/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + response.statusCode());
        }
        JsonNode root = objectMapper.readTree(response.body());
        if (root.has("error") && !root.get("error").isNull()) {
            throw new IllegalStateException(root.get("error").path("message").asText("RPC error"));
        }
        return root.get("result");
    }

    private List<String> buildRpcCandidates(String configuredRpc) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        if (configuredRpc != null && !configuredRpc.isBlank()
                && !"https://bsc-dataseed.binance.org".equalsIgnoreCase(configuredRpc.trim())) {
            try {
                set.add(validateRpcUrl(configuredRpc.trim()));
            } catch (IllegalArgumentException e) {
                log.warn("Bỏ qua custom BSC RPC URL không nằm trong allowlist an toàn: {}", e.getMessage());
            }
        }
        set.addAll(configuredFallbackRpcs);
        set.addAll(KEYLESS_FALLBACK_RPCS);
        return new ArrayList<>(set);
    }

    /**
     * Kiểm tra SSRF toàn diện: bắt buộc HTTPS, không user-info, nằm trong allowlist nhà cung cấp RPC tin cậy,
     * và toàn bộ IP phân giải phải là IP công khai (chặn IPv4/IPv6 loopback, private, link-local, CGNAT, metadata).
     */
    public static String validateRpcUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return DEFAULT_BSC_RPC_URL;
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("BSC RPC URL không đúng định dạng.");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("BSC RPC URL bắt buộc phải dùng HTTPS.");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException("BSC RPC URL không được chứa thông tin xác thực trong URL.");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("BSC RPC URL thiếu tên miền.");
        }
        String lowerHost = host.toLowerCase(Locale.ROOT);
        if (lowerHost.startsWith("[") || "localhost".equals(lowerHost)
                || lowerHost.endsWith(".local") || lowerHost.endsWith(".internal")
                || lowerHost.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) {
            throw new IllegalArgumentException("BSC RPC URL phải dùng tên miền HTTPS hợp lệ trong danh sách tin cậy (không dùng IP trực tiếp hoặc localhost).");
        }
        if (!isAllowedRpcDomain(lowerHost)) {
            throw new IllegalArgumentException("Tên miền RPC '" + lowerHost
                    + "' không nằm trong allowlist nhà cung cấp tin cậy (Binance, PublicNode, Ankr, NodeReal, QuickNode, Alchemy, Infura, LlamaRPC, 1RPC, Chainstack, BlastAPI, dRPC).");
        }
        try {
            assertPublicDnsResolution(lowerHost);
        } catch (SecurityException se) {
            throw new IllegalArgumentException(se.getMessage());
        } catch (Exception ignored) {
            // Nếu môi trường build/test offline chưa phân giải DNS ngay lúc lưu thì vẫn kiểm tra lại trước mỗi lệnh gọi RPC
        }
        return uri.toString();
    }

    public static boolean isAllowedRpcDomain(String lowerHost) {
        if (lowerHost == null || lowerHost.isBlank()) return false;
        for (String suffix : ALLOWED_RPC_HOST_SUFFIXES) {
            if (lowerHost.equals(suffix) || lowerHost.endsWith("." + suffix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Chống DNS rebinding: phân giải TẤT CẢ bản ghi A/AAAA và từ chối nếu có bất kỳ IP nội bộ / metadata nào.
     */
    public static void assertPublicDnsResolution(String host) throws Exception {
        InetAddress[] addresses = InetAddress.getAllByName(host);
        if (addresses == null || addresses.length == 0) {
            throw new SecurityException("Không phân giải được DNS cho RPC host: " + host);
        }
        for (InetAddress addr : addresses) {
            if (!isPublicIpAddress(addr)) {
                throw new SecurityException("Chặn kết nối SSRF/DNS-Rebinding tới IP không công khai: " + host);
            }
        }
    }

    public static boolean isPublicIpAddress(InetAddress addr) {
        if (addr == null) return false;
        if (addr.isAnyLocalAddress() || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress() || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return false;
        }
        byte[] b = addr.getAddress();
        if (addr instanceof Inet4Address && b.length == 4) {
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            if (b0 == 0 || b0 == 10 || b0 == 127 || b0 >= 224) return false;
            if (b0 == 169 && b1 == 254) return false;
            if (b0 == 100 && (b1 >= 64 && b1 <= 127)) return false;
            if (b0 == 172 && (b1 >= 16 && b1 <= 31)) return false;
            if (b0 == 192 && b1 == 168) return false;
            return true;
        }
        if (addr instanceof Inet6Address && b.length == 16) {
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) return false;
            if (b0 == 0xFE && (b1 & 0xC0) == 0x80) return false;
            boolean allZeroPrefix = true;
            for (int i = 0; i < 10; i++) {
                if (b[i] != 0) {
                    allZeroPrefix = false;
                    break;
                }
            }
            if (allZeroPrefix && ((b[10] == 0 && b[11] == 0) || ((b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF))) {
                try {
                    InetAddress v4 = InetAddress.getByAddress(new byte[]{b[12], b[13], b[14], b[15]});
                    return isPublicIpAddress(v4);
                } catch (Exception e) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    static long computeLookbackBlocks(Instant earliestCreatedAt) {
        if (earliestCreatedAt == null) {
            return DEFAULT_LOOKBACK_BLOCKS;
        }
        long elapsedSeconds = Math.max(60L, Duration.between(earliestCreatedAt, Instant.now()).getSeconds() + 180L);
        long needed = elapsedSeconds / 3L;
        return Math.max(DEFAULT_LOOKBACK_BLOCKS, Math.min(MAX_LOOKBACK_BLOCKS, needed));
    }

    public static String normalizeEvmAddress(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (!trimmed.matches("^0x[0-9a-f]{40}$")) {
            return null;
        }
        return trimmed;
    }

    public static BigDecimal parseEvmUint256ToUsdt(String hexData) {
        String clean = hexData.startsWith("0x") || hexData.startsWith("0X") ? hexData.substring(2) : hexData;
        if (clean.isBlank()) {
            return BigDecimal.ZERO;
        }
        BigInteger raw = new BigInteger(clean, 16);
        return new BigDecimal(raw).movePointLeft(18).stripTrailingZeros();
    }

    private static long parseHexLong(String hex) {
        if (hex == null || hex.isBlank()) return 0L;
        String clean = hex.startsWith("0x") || hex.startsWith("0X") ? hex.substring(2) : hex;
        return clean.isBlank() ? 0L : Long.parseUnsignedLong(clean, 16);
    }
}
