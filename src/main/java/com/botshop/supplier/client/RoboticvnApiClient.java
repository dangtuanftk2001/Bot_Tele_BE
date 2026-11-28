package com.botshop.supplier.client;

import com.botshop.common.security.CryptoService;
import com.botshop.supplier.dto.RoboticvnApiDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * HTTP Client cho Roboticvn Customer API v2.3.0 (https://api.roboticvn.com).
 * Xác thực qua header {@code x-api-key}, ngôn ngữ {@code ?locale=vi-VN}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RoboticvnApiClient {

    public static final String PROVIDER_TYPE = "ROBOTICVN";
    public static final String DEFAULT_BASE_URL = "https://api.roboticvn.com";
    public static final int DEFAULT_SYNC_INTERVAL_SECONDS = 120;
    public static final int MIN_SYNC_INTERVAL_SECONDS = 60;

    private static final int MAX_LIST_PAGES = 5; // Tối đa 500 sản phẩm
    private static final int CATALOG_CONCURRENCY = 2; // Nhẹ nhàng để tránh burst rate-limit 120 req/phút
    private static final long BACKGROUND_MIN_SPACING_MS = 120L;

    // Giới hạn cứng của Roboticvn là 120 req/phút -> chia hạn mức theo độ ưu tiên để KHÔNG BAO GIỜ nghẽn đơn thật của khách
    static final int LIMIT_HIGH_PER_MIN = 105;       // Đơn mua thật (/quote, /orders, /delivery) & Test kết nối
    static final int LIMIT_NORMAL_PER_MIN = 85;      // Làm mới tồn kho khi khách xem SP & cập nhật ví sau mua
    static final int LIMIT_BACKGROUND_PER_MIN = 70;  // Sync nền & tải danh mục Catalog

    enum RequestPriority {
        HIGH(LIMIT_HIGH_PER_MIN),
        NORMAL(LIMIT_NORMAL_PER_MIN),
        BACKGROUND(LIMIT_BACKGROUND_PER_MIN);

        final int maxPerMinute;

        RequestPriority(int maxPerMinute) {
            this.maxPerMinute = maxPerMinute;
        }
    }

    /**
     * Sliding-window rate limiter 60 giây có phân tầng ưu tiên + tự tôn trọng header Retry-After khi gặp 429.
     */
    static final class PriorityRateLimiter {
        private static final long WINDOW_MS = 60_000L;
        private final ArrayDeque<Long> timestamps = new ArrayDeque<>();
        private long cooldownUntilMs = 0L;
        private long lastBackgroundAtMs = 0L;

        synchronized boolean tryAcquire(RequestPriority priority, long nowMs) {
            prune(nowMs);
            if (priority != RequestPriority.HIGH && nowMs < cooldownUntilMs) {
                return false;
            }
            if (timestamps.size() >= priority.maxPerMinute) {
                return false;
            }
            timestamps.addLast(nowMs);
            if (priority == RequestPriority.BACKGROUND) {
                lastBackgroundAtMs = nowMs;
            }
            return true;
        }

        synchronized long computeBackgroundDelayMs(long nowMs) {
            long elapsed = nowMs - lastBackgroundAtMs;
            return elapsed >= BACKGROUND_MIN_SPACING_MS ? 0L : (BACKGROUND_MIN_SPACING_MS - elapsed);
        }

        synchronized void recordRateLimited(long nowMs, long retryAfterSeconds) {
            long clampedSec = Math.max(2L, Math.min(retryAfterSeconds, 60L));
            long until = nowMs + clampedSec * 1000L;
            if (until > cooldownUntilMs) {
                cooldownUntilMs = until;
            }
        }

        synchronized int currentWindowCount(long nowMs) {
            prune(nowMs);
            return timestamps.size();
        }

        private void prune(long nowMs) {
            long cutoff = nowMs - WINDOW_MS;
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                timestamps.removeFirst();
            }
        }
    }

    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;
    private final PriorityRateLimiter rateLimiter = new PriorityRateLimiter();

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private final ExecutorService catalogExecutor = Executors.newFixedThreadPool(CATALOG_CONCURRENCY, r -> {
        Thread t = new Thread(r, "roboticvn-catalog-fetch");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    public void shutdown() {
        catalogExecutor.shutdownNow();
    }

    public SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getBalance(SupplierConfig config) {
        return getBalanceWithPlainKey(config.getBaseUrl(), decryptKey(config), resolveTimeout(config));
    }

    /**
     * Chỉ lấy số dư ví (1 request /api/v2/wallet/balance, bỏ qua /api/v2/me) để giảm tải & tiết kiệm rate-limit
     * cho sync nền và cập nhật ví sau mỗi đơn hàng.
     */
    public SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getWalletBalanceOnly(SupplierConfig config) {
        String plainKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        SupplierApiClient.HttpCallResult<RoboticvnApiDtos.BalanceResponse> balRes =
                executeGet(config.getBaseUrl(), plainKey, timeoutMs, "/api/v2/wallet/balance?locale=vi-VN",
                        RoboticvnApiDtos.BalanceResponse.class, RequestPriority.NORMAL);
        if (!balRes.is2xx() || balRes.body() == null || balRes.body().getData() == null) {
            return new SupplierApiClient.HttpCallResult<>(
                    balRes.statusCode(), null, balRes.rawBody(), balRes.errorMessage(), balRes.transportUncertain());
        }
        SupplierApiDtos.BalanceResponse normalized = new SupplierApiDtos.BalanceResponse();
        normalized.setSuccess(true);
        normalized.setUsername(config.getLastRemoteUsername() != null ? config.getLastRemoteUsername() : "Roboticvn");
        normalized.setBalanceVnd(balRes.body().getCurrencyAmount("vnd"));
        normalized.setBalanceUsdt(balRes.body().getCurrencyAmount("usd"));
        return new SupplierApiClient.HttpCallResult<>(balRes.statusCode(), normalized, balRes.rawBody(), null, false);
    }

    public SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getBalanceWithPlainKey(
            String baseUrl, String plainApiKey, int timeoutMs) {
        SupplierApiClient.HttpCallResult<RoboticvnApiDtos.BalanceResponse> balRes =
                executeGet(baseUrl, plainApiKey, timeoutMs, "/api/v2/wallet/balance?locale=vi-VN",
                        RoboticvnApiDtos.BalanceResponse.class, RequestPriority.HIGH);
        if (!balRes.is2xx() || balRes.body() == null || balRes.body().getData() == null) {
            return new SupplierApiClient.HttpCallResult<>(
                    balRes.statusCode(), null, balRes.rawBody(), balRes.errorMessage(), balRes.transportUncertain());
        }

        String displayName = null;
        SupplierApiClient.HttpCallResult<RoboticvnApiDtos.MeResponse> meRes =
                executeGet(baseUrl, plainApiKey, timeoutMs, "/api/v2/me?locale=vi-VN",
                        RoboticvnApiDtos.MeResponse.class, RequestPriority.HIGH);
        if (meRes.is2xx() && meRes.body() != null && meRes.body().getData() != null) {
            displayName = meRes.body().getData().fullName();
        }

        SupplierApiDtos.BalanceResponse normalized = new SupplierApiDtos.BalanceResponse();
        normalized.setSuccess(true);
        normalized.setUsername(displayName != null ? displayName : "Roboticvn");
        normalized.setBalanceVnd(balRes.body().getCurrencyAmount("vnd"));
        normalized.setBalanceUsdt(balRes.body().getCurrencyAmount("usd"));
        return new SupplierApiClient.HttpCallResult<>(balRes.statusCode(), normalized, balRes.rawBody(), null, false);
    }

    /**
     * Tải toàn bộ danh mục sản phẩm + chi tiết biến thể từ Roboticvn (dùng cho màn hình Catalog nhập hàng).
     */
    public SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> getAllProductsFlattened(SupplierConfig config) {
        String apiKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        String baseUrl = config.getBaseUrl();

        List<RoboticvnApiDtos.ProductSummary> summaries = new ArrayList<>();
        int limit = 100;
        int offset = 0;
        for (int page = 0; page < MAX_LIST_PAGES; page++) {
            String path = "/api/v2/products?limit=" + limit + "&offset=" + offset + "&locale=vi-VN";
            SupplierApiClient.HttpCallResult<RoboticvnApiDtos.ProductListResponse> listRes =
                    executeGet(baseUrl, apiKey, timeoutMs, path, RoboticvnApiDtos.ProductListResponse.class, RequestPriority.BACKGROUND);
            if (!listRes.is2xx() || listRes.body() == null || listRes.body().getData() == null) {
                return new SupplierApiClient.HttpCallResult<>(
                        listRes.statusCode(), null, listRes.rawBody(), listRes.errorMessage(), listRes.transportUncertain());
            }
            List<RoboticvnApiDtos.ProductSummary> chunk = listRes.body().getData();
            if (chunk.isEmpty()) break;
            summaries.addAll(chunk);
            Integer total = listRes.body().getMeta() != null ? listRes.body().getMeta().getCount() : null;
            offset += chunk.size();
            if (chunk.size() < limit || (total != null && offset >= total)) {
                break;
            }
        }

        List<String> productIds = new ArrayList<>();
        for (RoboticvnApiDtos.ProductSummary summary : summaries) {
            if (summary != null && summary.getId() != null && !summary.getId().isBlank()) {
                productIds.add(summary.getId().trim());
            }
        }
        if (productIds.isEmpty()) {
            return new SupplierApiClient.HttpCallResult<>(200, List.of(), null, null, false);
        }

        // Tải song song giới hạn 2 luồng + pacing nhẹ để tôn trọng giới hạn 120 req/phút & chừa hạn mức cho đơn mua thật
        AtomicBoolean rateLimited = new AtomicBoolean(false);
        List<CompletableFuture<List<SupplierApiDtos.RemoteProduct>>> futures = new ArrayList<>(productIds.size());
        for (String productId : productIds) {
            futures.add(CompletableFuture.supplyAsync(() -> {
                if (rateLimited.get()) {
                    return List.of();
                }
                SupplierApiClient.HttpCallResult<RoboticvnApiDtos.ProductDetailResponse> detailRes =
                        getProductDetailWithPlainKey(baseUrl, apiKey, timeoutMs, productId, RequestPriority.BACKGROUND);
                if (detailRes.is2xx() && detailRes.body() != null && detailRes.body().getData() != null) {
                    return flattenProductDetail(detailRes.body().getData());
                }
                if (detailRes.statusCode() == 429) {
                    if (rateLimited.compareAndSet(false, true)) {
                        log.warn("Roboticvn rate limit/budget reached while loading catalog (stopped gracefully)");
                    }
                }
                return List.of();
            }, catalogExecutor));
        }

        List<SupplierApiDtos.RemoteProduct> flattened = new ArrayList<>();
        for (CompletableFuture<List<SupplierApiDtos.RemoteProduct>> f : futures) {
            try {
                List<SupplierApiDtos.RemoteProduct> chunk = f.join();
                if (chunk != null && !chunk.isEmpty()) {
                    flattened.addAll(chunk);
                }
            } catch (Exception ex) {
                log.debug("Roboticvn catalog parallel detail task error: {}", ex.getMessage());
            }
        }

        return new SupplierApiClient.HttpCallResult<>(200, flattened, null, null, false);
    }

    public record BatchFetchResult(
            List<SupplierApiDtos.RemoteProduct> products,
            Set<String> resolvedProductKeys,
            String partialError
    ) {}

    /**
     * Chỉ tải chi tiết các productId đã liên kết với shop (nhẹ & tránh rate limit khi sync nền).
     * Trả kèm tập {@code resolvedProductKeys} (những productId đã trả 2xx hoặc 404 chắc chắn) để
     * tránh đặt nhầm stock = 0 cho các sản phẩm chưa kịp tải khi gặp 429 / timeout.
     */
    public BatchFetchResult getProductsByKeysDetailed(SupplierConfig config, Collection<String> productKeys) {
        if (productKeys == null || productKeys.isEmpty()) {
            return new BatchFetchResult(List.of(), Set.of(), null);
        }
        String apiKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        String baseUrl = config.getBaseUrl();

        List<SupplierApiDtos.RemoteProduct> flattened = new ArrayList<>();
        Set<String> resolvedKeys = new LinkedHashSet<>();
        String lastError = null;

        for (String key : new LinkedHashSet<>(productKeys)) {
            if (key == null || key.isBlank()) continue;
            SupplierApiClient.HttpCallResult<RoboticvnApiDtos.ProductDetailResponse> detailRes =
                    getProductDetailWithPlainKey(baseUrl, apiKey, timeoutMs, key, RequestPriority.BACKGROUND);
            if (detailRes.is2xx() && detailRes.body() != null && detailRes.body().getData() != null) {
                flattened.addAll(flattenProductDetail(detailRes.body().getData()));
                resolvedKeys.add(key);
            } else if (detailRes.statusCode() == 404) {
                // Sản phẩm đã bị gỡ khỏi nguồn -> xác nhận đã kiểm tra (worker sẽ set stock = 0)
                resolvedKeys.add(key);
            } else {
                lastError = detailRes.errorMessage() != null ? detailRes.errorMessage() : ("HTTP " + detailRes.statusCode());
                if (detailRes.statusCode() == 429) {
                    log.warn("Roboticvn rate limit/budget hit during sync after {}/{} products",
                            resolvedKeys.size(), productKeys.size());
                    break;
                }
            }
        }
        return new BatchFetchResult(flattened, resolvedKeys, lastError);
    }

    /**
     * Chỉ tải chi tiết các productId đã liên kết với shop (nhẹ & tránh rate limit khi sync nền).
     */
    public SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> getProductsByKeysFlattened(
            SupplierConfig config, Collection<String> productKeys) {
        BatchFetchResult batch = getProductsByKeysDetailed(config, productKeys);
        if (batch.resolvedProductKeys().isEmpty() && batch.partialError() != null) {
            return new SupplierApiClient.HttpCallResult<>(500, null, null, batch.partialError(), false);
        }
        return new SupplierApiClient.HttpCallResult<>(200, batch.products(), null, batch.partialError(), false);
    }

    public SupplierApiClient.HttpCallResult<RoboticvnApiDtos.ProductDetailResponse> getProductDetail(
            SupplierConfig config, String productId) {
        return getProductDetailWithPlainKey(config.getBaseUrl(), decryptKey(config), resolveTimeout(config),
                productId, RequestPriority.NORMAL);
    }

    private SupplierApiClient.HttpCallResult<RoboticvnApiDtos.ProductDetailResponse> getProductDetailWithPlainKey(
            String baseUrl, String plainApiKey, int timeoutMs, String productId, RequestPriority priority) {
        String encoded = URLEncoder.encode(productId.trim(), StandardCharsets.UTF_8);
        return executeGet(baseUrl, plainApiKey, timeoutMs,
                "/api/v2/products/" + encoded + "?locale=vi-VN", RoboticvnApiDtos.ProductDetailResponse.class, priority);
    }

    public SupplierApiClient.HttpCallResult<RoboticvnApiDtos.ProductQuoteResponse> quoteProductVnd(
            SupplierConfig config, String productId, String variantId, int quantity) {
        String encoded = URLEncoder.encode(productId.trim(), StandardCharsets.UTF_8);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("variant_id", variantId);
        payload.put("quantity", quantity);
        payload.put("currency_code", "vnd");
        return executePost(config.getBaseUrl(), decryptKey(config), resolveTimeout(config),
                "/api/v2/products/" + encoded + "/quote?locale=vi-VN", payload,
                RoboticvnApiDtos.ProductQuoteResponse.class, RequestPriority.HIGH);
    }

    public SupplierApiClient.HttpCallResult<RoboticvnApiDtos.CheckoutResponse> createWalletOrderVnd(
            SupplierConfig config, String variantId, int quantity) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("variant_id", variantId);
        item.put("quantity", quantity);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("items", List.of(item));
        payload.put("currency_code", "vnd");
        payload.put("payment_method", "wallet");

        return executePost(config.getBaseUrl(), decryptKey(config), resolveTimeout(config),
                "/api/v2/orders?locale=vi-VN", payload, RoboticvnApiDtos.CheckoutResponse.class, RequestPriority.HIGH);
    }

    public SupplierApiClient.HttpCallResult<RoboticvnApiDtos.DeliveryResponse> getOrderDelivery(
            SupplierConfig config, String orderId) {
        String encoded = URLEncoder.encode(orderId.trim(), StandardCharsets.UTF_8);
        return executeGet(config.getBaseUrl(), decryptKey(config), resolveTimeout(config),
                "/api/v2/orders/" + encoded + "/delivery?locale=vi-VN",
                RoboticvnApiDtos.DeliveryResponse.class, RequestPriority.HIGH);
    }

    public static List<SupplierApiDtos.RemoteProduct> flattenProductDetail(RoboticvnApiDtos.ProductDetail detail) {
        if (detail == null || detail.getVariants() == null || detail.getVariants().isEmpty()) {
            return List.of();
        }
        List<SupplierApiDtos.RemoteProduct> list = new ArrayList<>();
        String prodTitle = detail.getTitle() != null ? detail.getTitle().trim() : "";
        boolean singleVariant = detail.getVariants().size() == 1;

        for (RoboticvnApiDtos.ProductVariant v : detail.getVariants()) {
            if (v == null || v.getId() == null || v.getId().isBlank()) continue;
            String varTitle = v.getTitle() != null ? v.getTitle().trim() : "";
            String displayName;
            if (varTitle.isEmpty() || "default".equalsIgnoreCase(varTitle)
                    || (singleVariant && varTitle.equalsIgnoreCase(prodTitle))) {
                displayName = prodTitle.isEmpty() ? varTitle : prodTitle;
            } else if (prodTitle.isEmpty() || varTitle.toLowerCase(Locale.ROOT).contains(prodTitle.toLowerCase(Locale.ROOT))) {
                displayName = varTitle;
            } else {
                displayName = prodTitle + " - " + varTitle;
            }

            boolean inStock = Boolean.TRUE.equals(v.getInStock());
            int qty = (inStock && v.getAvailableQuantity() != null) ? Math.max(0, v.getAvailableQuantity()) : 0;

            SupplierApiDtos.RemoteProduct rp = new SupplierApiDtos.RemoteProduct();
            rp.setExternalProductKey(detail.getId());
            rp.setExternalVariantKey(v.getId());
            rp.setName(displayName);
            rp.setPriceVnd(v.getPrice("vnd"));
            rp.setPriceUsdt(v.getPrice("usd"));
            rp.setStock(qty);
            rp.setDescription(v.getDescription() != null && !v.getDescription().isBlank()
                    ? v.getDescription()
                    : detail.getDescription());
            rp.setThumbnail(detail.getThumbnail());
            rp.setDeliveryInstructions(v.getDeliveryInstructions());
            rp.setResellerNotes(v.getResellerNotes());
            rp.setManualUpgrade(Boolean.TRUE.equals(v.getManualUpgrade()));
            list.add(rp);
        }
        return list;
    }

    public static List<String> formatDeliveryCredentials(RoboticvnApiDtos.DeliveryResponse deliveryResponse) {
        if (deliveryResponse == null) return List.of();
        List<String> formatted = new ArrayList<>();
        for (RoboticvnApiDtos.DeliveryItem item : deliveryResponse.resolveDeliveredItems()) {
            if (item == null) continue;
            String line = formatSingleDeliveryItem(item);
            if (line != null && !line.isBlank()) {
                formatted.add(line);
            }
        }
        return formatted;
    }

    public static String formatSingleDeliveryItem(RoboticvnApiDtos.DeliveryItem item) {
        String acc = item.getAccount() != null ? item.getAccount().trim() : "";
        String pass = item.getPassword() != null ? item.getPassword().trim() : "";
        String info = item.getAdditionalInfo() != null ? item.getAdditionalInfo().trim() : "";

        StringBuilder sb = new StringBuilder();
        if (!acc.isEmpty()) {
            sb.append(acc);
        }
        if (!pass.isEmpty()) {
            if (!sb.isEmpty()) sb.append(" | ");
            sb.append(pass);
        }
        if (!info.isEmpty()) {
            if (!sb.isEmpty()) {
                sb.append(info.contains("\n") ? "\n" : " | ");
            }
            sb.append(info);
        }
        return sb.toString().trim();
    }

    private <T> SupplierApiClient.HttpCallResult<T> executeGet(
            String baseUrl, String apiKey, int timeoutMs, String path, Class<T> responseType, RequestPriority priority) {
        if (apiKey == null || apiKey.isBlank()) {
            return new SupplierApiClient.HttpCallResult<>(0, null, null, "Chưa cấu hình API Key nguồn hàng", false);
        }
        if (!acquireRateSlot(priority)) {
            return new SupplierApiClient.HttpCallResult<>(
                    429, null, null, "Đang tạm giãn lưu lượng Roboticvn (giới hạn 120 req/phút, ưu tiên đơn khách)", false);
        }
        try {
            String url = normalizeBaseUrl(baseUrl) + path;
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("x-api-key", apiKey)
                    .header("Accept", "application/json")
                    .header("Accept-Language", "vi-VN")
                    .GET()
                    .build();
            return sendAndParse(request, responseType);
        } catch (Exception e) {
            log.warn("Roboticvn GET {} failed: {}", path, e.getMessage());
            return new SupplierApiClient.HttpCallResult<>(0, null, null, e.getMessage(), true);
        }
    }

    private <T> SupplierApiClient.HttpCallResult<T> executePost(
            String baseUrl, String apiKey, int timeoutMs, String path, Object payload, Class<T> responseType, RequestPriority priority) {
        if (apiKey == null || apiKey.isBlank()) {
            return new SupplierApiClient.HttpCallResult<>(0, null, null, "Chưa cấu hình API Key nguồn hàng", false);
        }
        if (!acquireRateSlot(priority)) {
            return new SupplierApiClient.HttpCallResult<>(
                    429, null, null, "Đang chạm ngưỡng lưu lượng Roboticvn (120 req/phút), vui lòng thử lại sau ít giây", false);
        }
        try {
            String url = normalizeBaseUrl(baseUrl) + path;
            String json = objectMapper.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("x-api-key", apiKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("Accept-Language", "vi-VN")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            return sendAndParse(request, responseType);
        } catch (Exception e) {
            log.warn("Roboticvn POST {} failed: {}", path, e.getMessage());
            return new SupplierApiClient.HttpCallResult<>(0, null, null, e.getMessage(), true);
        }
    }

    private boolean acquireRateSlot(RequestPriority priority) {
        if (priority == RequestPriority.BACKGROUND) {
            long delay = rateLimiter.computeBackgroundDelayMs(System.currentTimeMillis());
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return rateLimiter.tryAcquire(priority, System.currentTimeMillis());
    }

    private <T> SupplierApiClient.HttpCallResult<T> sendAndParse(HttpRequest request, Class<T> responseType) throws Exception {
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int status = response.statusCode();
        String raw = response.body();

        if (status == 429) {
            long retryAfterSec = parseRetryAfterSeconds(response);
            rateLimiter.recordRateLimited(System.currentTimeMillis(), retryAfterSec);
        }

        if (isCloudflareChallenge(raw)) {
            return new SupplierApiClient.HttpCallResult<>(
                    status,
                    null,
                    raw,
                    "API nguồn đang bị Cloudflare chặn (HTTP " + status + "). Kiểm tra lại cấu hình whitelist IP / API Key bên nguồn.",
                    false);
        }

        T parsed = null;
        String error = null;
        if (raw != null && !raw.isBlank() && status >= 200 && status < 300) {
            try {
                parsed = objectMapper.readValue(raw, responseType);
            } catch (Exception parseEx) {
                log.debug("Failed to parse Roboticvn response (status={}): {}", status, parseEx.getMessage());
                error = "Phản hồi từ API Roboticvn không hợp lệ (HTTP " + status + ")";
            }
        }
        if (error == null && status >= 400) {
            error = extractErrorMessage(raw, status);
        }
        return new SupplierApiClient.HttpCallResult<>(status, parsed, raw, error, false);
    }

    private long parseRetryAfterSeconds(HttpResponse<?> response) {
        return response.headers().firstValue("Retry-After")
                .map(val -> {
                    try {
                        return Long.parseLong(val.trim());
                    } catch (NumberFormatException ignored) {
                        return 10L;
                    }
                })
                .orElse(10L);
    }

    private boolean isCloudflareChallenge(String raw) {
        if (raw == null || raw.isBlank()) return false;
        String head = raw.length() > 1200 ? raw.substring(0, 1200) : raw;
        return head.contains("_cf_chl_opt") || (head.contains("<html") && head.contains("Just a moment"));
    }

    private String extractErrorMessage(String raw, int status) {
        if (raw != null && !raw.isBlank()) {
            try {
                var node = objectMapper.readTree(raw);
                var errNode = node.path("error");
                if (errNode.isObject()) {
                    String msg = errNode.path("message").asText(null);
                    String code = errNode.path("code").asText(null);
                    if (msg != null && !msg.isBlank()) {
                        return (code != null && !code.isBlank()) ? "[" + code + "] " + msg : msg;
                    }
                } else if (errNode.isTextual()) {
                    return errNode.asText();
                }
                if (node.has("message") && !node.get("message").isNull()) {
                    return node.get("message").asText();
                }
            } catch (Exception ignored) {
            }
        }
        return "HTTP " + status;
    }

    private String decryptKey(SupplierConfig config) {
        if (config == null || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            return null;
        }
        return cryptoService.decrypt(config.getApiKeyEncrypted());
    }

    private int resolveTimeout(SupplierConfig config) {
        if (config == null || config.getTimeoutMs() == null || config.getTimeoutMs() < 3000) {
            return 15000;
        }
        return Math.min(config.getTimeoutMs(), 60000);
    }

    private String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return DEFAULT_BASE_URL;
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
