package com.botshop.supplier.client;

import com.botshop.common.security.CryptoService;
import com.botshop.supplier.dto.CanBoSoApiDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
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
import java.util.*;

/**
 * HTTP Client cho CanBoSo Buyer API v2.2.0 (https://canboso.com/api/swagger).
 * Xác thực qua buyer key ({@code x-buyer-key} header + {@code key} query/body).
 * Tôn trọng tuyệt đối hạn mức 60 req/phút (30 req/phút cho products/balance/orders)
 * và header {@code Retry-After} khi gặp 429 để tránh phạt leo thang.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CanBoSoApiClient {

    public static final String PROVIDER_TYPE = "CANBOSO";
    public static final String DEFAULT_BASE_URL = "https://canboso.com";
    public static final int DEFAULT_SYNC_INTERVAL_SECONDS = 60;
    public static final int MIN_SYNC_INTERVAL_SECONDS = 30;

    static final int LIMIT_HIGH_PER_MIN = 52;       // Đơn mua thật (/purchase) & Test kết nối
    static final int LIMIT_BACKGROUND_PER_MIN = 24; // Sync nền /products & /balance (dưới ngưỡng 30/phút)

    enum RequestPriority {
        HIGH(LIMIT_HIGH_PER_MIN),
        BACKGROUND(LIMIT_BACKGROUND_PER_MIN);

        final int maxPerMinute;

        RequestPriority(int maxPerMinute) {
            this.maxPerMinute = maxPerMinute;
        }
    }

    static final class SlidingWindowLimiter {
        private static final long WINDOW_MS = 60_000L;
        private final ArrayDeque<Long> timestamps = new ArrayDeque<>();
        private long cooldownUntilMs = 0L;

        synchronized boolean tryAcquire(RequestPriority priority, long nowMs) {
            prune(nowMs);
            if (nowMs < cooldownUntilMs) {
                return false;
            }
            if (timestamps.size() >= priority.maxPerMinute) {
                return false;
            }
            timestamps.addLast(nowMs);
            return true;
        }

        synchronized void recordRateLimited(long nowMs, long retryAfterSeconds) {
            long clampedSec = Math.max(5L, Math.min(retryAfterSeconds, 3600L));
            long until = nowMs + clampedSec * 1000L;
            if (until > cooldownUntilMs) {
                cooldownUntilMs = until;
            }
        }

        synchronized long remainingCooldownSeconds(long nowMs) {
            long diff = cooldownUntilMs - nowMs;
            return diff > 0 ? (diff + 999L) / 1000L : 0L;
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
    private final SlidingWindowLimiter rateLimiter = new SlidingWindowLimiter();

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getBalance(SupplierConfig config) {
        return getBalanceWithPlainKey(config.getBaseUrl(), decryptKey(config), resolveTimeout(config), RequestPriority.BACKGROUND);
    }

    public SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getBalanceWithPlainKey(
            String baseUrl, String plainApiKey, int timeoutMs) {
        return getBalanceWithPlainKey(baseUrl, plainApiKey, timeoutMs, RequestPriority.HIGH);
    }

    private SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getBalanceWithPlainKey(
            String baseUrl, String plainApiKey, int timeoutMs, RequestPriority priority) {
        String encodedKey = URLEncoder.encode(plainApiKey != null ? plainApiKey.trim() : "", StandardCharsets.UTF_8);
        String path = "/api/v2/telegram-buyer/balance?key=" + encodedKey;
        SupplierApiClient.HttpCallResult<CanBoSoApiDtos.BalanceResponse> res =
                executeGet(baseUrl, plainApiKey, timeoutMs, path, CanBoSoApiDtos.BalanceResponse.class, priority);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess()) {
            String err = res.errorMessage();
            if (err == null && res.body() != null && res.body().getMessage() != null) {
                err = res.body().getMessage();
            }
            return new SupplierApiClient.HttpCallResult<>(
                    res.statusCode(), null, res.rawBody(), err, res.transportUncertain());
        }

        CanBoSoApiDtos.BalanceResponse raw = res.body();
        SupplierApiDtos.BalanceResponse normalized = normalizeBalance(raw);
        return new SupplierApiClient.HttpCallResult<>(res.statusCode(), normalized, res.rawBody(), null, false);
    }

    public SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> getProductsNormalized(SupplierConfig config) {
        String plainKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        String baseUrl = normalizeBaseUrl(config.getBaseUrl());
        String encodedKey = URLEncoder.encode(plainKey, StandardCharsets.UTF_8);
        String path = "/api/v2/telegram-buyer/products?key=" + encodedKey;

        SupplierApiClient.HttpCallResult<CanBoSoApiDtos.ProductsResponse> res =
                executeGet(baseUrl, plainKey, timeoutMs, path, CanBoSoApiDtos.ProductsResponse.class, RequestPriority.BACKGROUND);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess()) {
            String err = res.errorMessage();
            if (err == null && res.body() != null && res.body().getMessage() != null) {
                err = res.body().getMessage();
            }
            return new SupplierApiClient.HttpCallResult<>(
                    res.statusCode(), null, res.rawBody(), err, res.transportUncertain());
        }

        List<SupplierApiDtos.RemoteProduct> normalized = normalizeProducts(
                res.body().getProducts(), baseUrl, config.getLastUsdtVndRate());
        return new SupplierApiClient.HttpCallResult<>(res.statusCode(), normalized, res.rawBody(), null, false);
    }

    public SupplierApiClient.HttpCallResult<CanBoSoApiDtos.PurchaseResponse> purchaseAccountProduct(
            SupplierConfig config, String productId, int quantity, String idempotencyKey) {
        String plainKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        String safeIdemKey = normalizeIdempotencyKey(idempotencyKey);

        CanBoSoApiDtos.PurchaseRequest body = CanBoSoApiDtos.PurchaseRequest.builder()
                .key(plainKey)
                .productId(productId != null ? productId.trim() : null)
                .quantity(Math.max(1, quantity))
                .build();

        return executePost(config.getBaseUrl(), plainKey, timeoutMs,
                "/api/v2/telegram-buyer/purchase", body, safeIdemKey, CanBoSoApiDtos.PurchaseResponse.class);
    }

    public static SupplierApiDtos.BalanceResponse normalizeBalance(CanBoSoApiDtos.BalanceResponse raw) {
        SupplierApiDtos.BalanceResponse normalized = new SupplierApiDtos.BalanceResponse();
        normalized.setSuccess(true);

        String displayName = "CanBoSo";
        if (raw.getRequester() != null) {
            if (raw.getRequester().getName() != null && !raw.getRequester().getName().isBlank()) {
                displayName = raw.getRequester().getName().trim();
            } else if (raw.getRequester().getChatId() != null) {
                displayName = "CanBoSo #" + raw.getRequester().getChatId();
            }
        }
        normalized.setUsername(displayName);

        BigDecimal balanceVnd = raw.getBalanceVnd();
        if (balanceVnd == null && "VND".equalsIgnoreCase(raw.getWalletCurrency())) {
            balanceVnd = raw.getBalance();
        }
        if (balanceVnd == null && raw.getBalanceUsd() != null && raw.getUsdRate() != null && raw.getUsdRate().signum() > 0) {
            balanceVnd = raw.getBalanceUsd().multiply(raw.getUsdRate()).setScale(0, RoundingMode.HALF_UP);
        }
        normalized.setBalanceVnd(balanceVnd);
        normalized.setBalanceUsdt(raw.getUsdtBalance() != null ? raw.getUsdtBalance() : raw.getBalanceUsd());
        normalized.setUsdtVnd(raw.getUsdRate());
        return normalized;
    }

    public static List<SupplierApiDtos.RemoteProduct> normalizeProducts(
            List<CanBoSoApiDtos.ProductItem> items, String baseUrl, BigDecimal fallbackUsdRate) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        String cleanBase = normalizeBaseUrl(baseUrl);
        List<SupplierApiDtos.RemoteProduct> result = new ArrayList<>();
        for (CanBoSoApiDtos.ProductItem item : items) {
            if (item == null || item.getProductId() == null || item.getProductId().isBlank()) {
                continue;
            }
            SupplierApiDtos.RemoteProduct rp = new SupplierApiDtos.RemoteProduct();
            rp.setExternalProductKey(item.getProductId().trim());
            rp.setName(item.getName() != null && !item.getName().isBlank() ? item.getName().trim() : item.getProductId().trim());
            rp.setDescription(item.getDescription());

            if (item.getImage() != null && !item.getImage().isBlank()) {
                String img = item.getImage().trim();
                if (img.startsWith("http://") || img.startsWith("https://")) {
                    rp.setThumbnail(img);
                } else if (img.startsWith("/")) {
                    rp.setThumbnail(cleanBase + img);
                }
            }

            int stock = (item.getAvailability() != null && item.getAvailability().getAvailable() != null)
                    ? Math.max(0, item.getAvailability().getAvailable())
                    : 0;
            rp.setStock(stock);

            BigDecimal priceVnd = null;
            BigDecimal priceUsdt = null;
            if (item.getPrice() != null && item.getPrice().getAmount() != null) {
                if ("USD".equalsIgnoreCase(item.getPrice().getCurrency())
                        || "USDT".equalsIgnoreCase(item.getPrice().getCurrency())) {
                    priceUsdt = item.getPrice().getAmount();
                    if (fallbackUsdRate != null && fallbackUsdRate.signum() > 0) {
                        priceVnd = priceUsdt.multiply(fallbackUsdRate).setScale(0, RoundingMode.CEILING);
                    }
                } else {
                    priceVnd = item.getPrice().getAmount();
                }
            }
            rp.setPriceVnd(priceVnd);
            rp.setPriceUsdt(priceUsdt);

            // Nếu nguồn có khuyến mãi bulk_discount -> lưu mức giá ưu đãi theo số lượng
            final BigDecimal effectivePriceVnd = priceVnd;
            if (item.getPromotions() != null && effectivePriceVnd != null && effectivePriceVnd.signum() > 0) {
                item.getPromotions().stream()
                        .filter(p -> p != null && p.getMinQty() != null && p.getMinQty() > 1
                                && p.getPercent() != null && p.getPercent().signum() > 0
                                && p.getPercent().compareTo(BigDecimal.valueOf(100)) < 0)
                        .min(Comparator.comparingInt(CanBoSoApiDtos.ProductPromotion::getMinQty))
                        .ifPresent(promo -> {
                            BigDecimal multiplier = BigDecimal.valueOf(100).subtract(promo.getPercent())
                                    .divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
                            rp.setDiscountThreshold(promo.getMinQty());
                            rp.setDiscountPriceVnd(effectivePriceVnd.multiply(multiplier).setScale(0, RoundingMode.HALF_UP));
                        });
            }

            // Sản phẩm slot / upgrade_account yêu cầu email hoặc danh sách tài khoản khách & seller duyệt tay
            boolean requiresExtraInput = !"account".equalsIgnoreCase(item.getProductType());
            if (!requiresExtraInput && item.getPurchaseRequirements() != null) {
                CanBoSoApiDtos.PurchaseRequirements req = item.getPurchaseRequirements();
                if (Boolean.TRUE.equals(req.getCustomerEmail())
                        || Boolean.TRUE.equals(req.getCustomerAccounts())
                        || Boolean.TRUE.equals(req.getSlotMonths())) {
                    requiresExtraInput = true;
                }
            }
            rp.setManualUpgrade(requiresExtraInput);
            if (requiresExtraInput) {
                rp.setResellerNotes("Loại sản phẩm CanBoSo: " + (item.getProductType() != null ? item.getProductType() : "special")
                        + " (yêu cầu thông tin khách hàng / xử lý thủ công)");
            }
            result.add(rp);
        }
        return result;
    }

    public static List<String> formatDeliveredAccounts(List<CanBoSoApiDtos.DeliveredAccount> accounts) {
        if (accounts == null || accounts.isEmpty()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>(accounts.size());
        for (CanBoSoApiDtos.DeliveredAccount acc : accounts) {
            if (acc == null) continue;
            List<String> parts = new ArrayList<>();
            if (acc.getUser() != null && !acc.getUser().isBlank()) {
                parts.add(acc.getUser().trim());
            }
            if (acc.getPassword() != null && !acc.getPassword().isBlank()) {
                parts.add(acc.getPassword().trim());
            }
            if (acc.getVerifyEmail() != null && !acc.getVerifyEmail().isBlank()) {
                parts.add("Email: " + acc.getVerifyEmail().trim());
            }
            if (acc.getExpiryText() != null && !acc.getExpiryText().isBlank()) {
                parts.add("HSD: " + acc.getExpiryText().trim());
            }
            if (acc.getOtherInfo() != null && !acc.getOtherInfo().isBlank()) {
                parts.add(acc.getOtherInfo().trim());
            }
            if (!parts.isEmpty()) {
                lines.add(String.join(" | ", parts));
            }
        }
        return lines;
    }

    static String normalizeIdempotencyKey(String rawKey) {
        String clean = rawKey == null ? "" : rawKey.trim().replaceAll("[^a-zA-Z0-9_-]", "");
        if (clean.length() < 8) {
            clean = "botshop-" + clean + "-" + UUID.randomUUID().toString().substring(0, 8);
        }
        if (clean.length() > 128) {
            clean = clean.substring(0, 128);
        }
        return clean;
    }

    private <T> SupplierApiClient.HttpCallResult<T> executeGet(
            String baseUrl, String plainApiKey, int timeoutMs, String path, Class<T> responseType, RequestPriority priority) {
        long nowMs = System.currentTimeMillis();
        if (!rateLimiter.tryAcquire(priority, nowMs)) {
            long waitSec = Math.max(1L, rateLimiter.remainingCooldownSeconds(nowMs));
            return new SupplierApiClient.HttpCallResult<>(429, null, null,
                    "Tạm giới hạn tốc độ gọi CanBoSo (đợi " + waitSec + "s để tránh vượt rate-limit)", false);
        }
        try {
            String fullUrl = normalizeBaseUrl(baseUrl) + path;
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(fullUrl))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Accept", "application/json")
                    .header("User-Agent", "BotShop-CanBoSoClient/1.0")
                    .GET();
            if (plainApiKey != null && !plainApiKey.isBlank()) {
                reqBuilder.header("x-buyer-key", plainApiKey.trim());
            }
            HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
            return parseResponse(response, responseType);
        } catch (Exception e) {
            log.warn("CanBoSo GET {} thất bại: {}", path.split("\\?")[0], e.getMessage());
            return new SupplierApiClient.HttpCallResult<>(0, null, null, e.getMessage(), true);
        }
    }

    private <T> SupplierApiClient.HttpCallResult<T> executePost(
            String baseUrl, String plainApiKey, int timeoutMs, String path, Object body,
            String idempotencyKey, Class<T> responseType) {
        long nowMs = System.currentTimeMillis();
        if (!rateLimiter.tryAcquire(RequestPriority.HIGH, nowMs)) {
            long waitSec = Math.max(1L, rateLimiter.remainingCooldownSeconds(nowMs));
            return new SupplierApiClient.HttpCallResult<>(429, null, null,
                    "CanBoSo đang trong thời gian chờ rate-limit (" + waitSec + "s)", false);
        }
        try {
            String fullUrl = normalizeBaseUrl(baseUrl) + path;
            String json = objectMapper.writeValueAsString(body);
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(fullUrl))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("User-Agent", "BotShop-CanBoSoClient/1.0")
                    .header("Idempotency-Key", idempotencyKey)
                    .POST(HttpRequest.BodyPublishers.ofString(json));
            if (plainApiKey != null && !plainApiKey.isBlank()) {
                reqBuilder.header("x-buyer-key", plainApiKey.trim());
            }
            HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
            return parseResponse(response, responseType);
        } catch (Exception e) {
            log.warn("CanBoSo POST {} thất bại: {}", path, e.getMessage());
            return new SupplierApiClient.HttpCallResult<>(0, null, null, e.getMessage(), true);
        }
    }

    private <T> SupplierApiClient.HttpCallResult<T> parseResponse(HttpResponse<String> response, Class<T> responseType) {
        int code = response.statusCode();
        String raw = response.body();
        if (code == 429) {
            long retryAfter = extractRetryAfterSeconds(response, raw);
            rateLimiter.recordRateLimited(System.currentTimeMillis(), retryAfter);
            String msg = extractErrorMessage(raw);
            return new SupplierApiClient.HttpCallResult<>(429, null, raw,
                    msg != null ? msg : ("CanBoSo HTTP 429 (chờ " + retryAfter + "s)"), false);
        }
        if (code >= 200 && code < 300) {
            try {
                T parsed = objectMapper.readValue(raw, responseType);
                return new SupplierApiClient.HttpCallResult<>(code, parsed, raw, null, false);
            } catch (Exception e) {
                log.warn("Không parse được JSON từ CanBoSo (HTTP {}): {}", code, e.getMessage());
                return new SupplierApiClient.HttpCallResult<>(code, null, raw, "JSON không hợp lệ từ CanBoSo", false);
            }
        }
        String err = extractErrorMessage(raw);
        if (err == null || err.isBlank()) {
            err = "HTTP " + code;
        }
        return new SupplierApiClient.HttpCallResult<>(code, null, raw, err, false);
    }

    private long extractRetryAfterSeconds(HttpResponse<String> response, String rawBody) {
        Optional<String> header = response.headers().firstValue("Retry-After");
        if (header.isPresent()) {
            try {
                long sec = Long.parseLong(header.get().trim());
                if (sec > 0) return sec;
            } catch (NumberFormatException ignored) {}
        }
        if (rawBody != null && !rawBody.isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(rawBody);
                JsonNode rl = root.path("rateLimit").path("retryAfter");
                if (rl.isNumber() && rl.asLong() > 0) {
                    return rl.asLong();
                }
            } catch (Exception ignored) {}
        }
        return 15L;
    }

    private String extractErrorMessage(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            JsonNode root = objectMapper.readTree(raw);
            if (root.has("message") && root.get("message").isTextual()) {
                return root.get("message").asText();
            }
            if (root.has("error") && root.get("error").isTextual()) {
                return root.get("error").asText();
            }
            if (root.has("code") && root.get("code").isTextual()) {
                return root.get("code").asText();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private String decryptKey(SupplierConfig config) {
        if (config == null || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            throw new IllegalStateException("Chưa cấu hình API Key nguồn CanBoSo");
        }
        return cryptoService.decrypt(config.getApiKeyEncrypted()).trim();
    }

    private static int resolveTimeout(SupplierConfig config) {
        int t = (config != null && config.getTimeoutMs() != null) ? config.getTimeoutMs() : 15000;
        return Math.max(3000, Math.min(t, 60000));
    }

    public static String normalizeBaseUrl(String baseUrl) {
        String url = (baseUrl == null || baseUrl.isBlank()) ? DEFAULT_BASE_URL : baseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }
}
