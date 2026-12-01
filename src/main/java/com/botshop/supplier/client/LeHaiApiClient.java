package com.botshop.supplier.client;

import com.botshop.common.security.CryptoService;
import com.botshop.supplier.dto.LeHaiApiDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Client for LeHai Premium Buyer API v1.5.0 (https://api.lehaipremium.me/docs).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class LeHaiApiClient {

    public static final String PROVIDER_TYPE = "LEHAIPREMIUM";
    public static final String DEFAULT_BASE_URL = "https://api.lehaipremium.me";
    public static final int DEFAULT_SYNC_INTERVAL_SECONDS = 60;
    public static final int MIN_SYNC_INTERVAL_SECONDS = 15;
    public static final int MAX_QUANTITY_PER_ORDER = 1000;

    public static final String ATTR_PURCHASE_TYPE = "lehaiPurchaseType";
    public static final String ATTR_REQUIRES_CUSTOMER_EMAIL = "requiresCustomerEmail";

    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;
    private final AtomicLong cooldownUntilMs = new AtomicLong(0L);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getBalance(SupplierConfig config) {
        return getBalanceWithPlainKey(config.getBaseUrl(), decryptKey(config), resolveTimeout(config), true);
    }

    public SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getBalanceWithPlainKey(
            String baseUrl, String plainApiKey, int timeoutMs) {
        return getBalanceWithPlainKey(baseUrl, plainApiKey, timeoutMs, false);
    }

    private SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getBalanceWithPlainKey(
            String baseUrl, String plainApiKey, int timeoutMs, boolean honorCooldown) {
        SupplierApiClient.HttpCallResult<LeHaiApiDtos.BalanceResponse> res = executeGet(
                baseUrl, plainApiKey, timeoutMs, "/api/telegram-buyer/balance",
                LeHaiApiDtos.BalanceResponse.class, honorCooldown);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess()) {
            String err = res.errorMessage();
            if ((err == null || err.isBlank()) && res.body() != null) {
                err = formatError(res.body().getErrorCode(), res.body().getDetail());
            }
            return new SupplierApiClient.HttpCallResult<>(
                    res.statusCode(), null, res.rawBody(), err, res.transportUncertain());
        }
        return new SupplierApiClient.HttpCallResult<>(
                res.statusCode(), normalizeBalance(res.body()), res.rawBody(), null, false);
    }

    public SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> getProductsNormalized(SupplierConfig config) {
        String plainKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        SupplierApiClient.HttpCallResult<LeHaiApiDtos.ProductsResponse> res = executeGet(
                config.getBaseUrl(), plainKey, timeoutMs, "/api/telegram-buyer/products",
                LeHaiApiDtos.ProductsResponse.class, true);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess()) {
            String err = res.errorMessage();
            if ((err == null || err.isBlank()) && res.body() != null) {
                err = formatError(res.body().getErrorCode(), res.body().getDetail());
            }
            return new SupplierApiClient.HttpCallResult<>(
                    res.statusCode(), null, res.rawBody(), err, res.transportUncertain());
        }
        List<SupplierApiDtos.RemoteProduct> normalized = normalizeProducts(
                res.body().getProducts(), config.getLastUsdtVndRate());
        return new SupplierApiClient.HttpCallResult<>(res.statusCode(), normalized, res.rawBody(), null, false);
    }

    public SupplierApiClient.HttpCallResult<LeHaiApiDtos.PurchaseResponse> purchaseInstant(
            SupplierConfig config, String productId, int quantity, String customerEmail, String idempotencyKey) {
        String plainKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        LeHaiApiDtos.PurchaseRequest body = LeHaiApiDtos.PurchaseRequest.builder()
                .productId(productId != null ? productId.trim() : null)
                .quantity(Math.max(1, quantity))
                .customerEmail(customerEmail != null && !customerEmail.isBlank() ? customerEmail.trim() : null)
                .idempotencyKey(normalizeIdempotencyKey(idempotencyKey))
                .build();
        return executePost(config.getBaseUrl(), plainKey, timeoutMs,
                "/api/telegram-buyer/purchase", body, LeHaiApiDtos.PurchaseResponse.class);
    }

    public SupplierApiClient.HttpCallResult<LeHaiApiDtos.ChatGptBusinessOrderResponse> createChatGptBusinessOrder(
            SupplierConfig config, String productId, List<String> emails, String idempotencyKey) {
        String plainKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        LeHaiApiDtos.ChatGptBusinessPurchaseRequest body = LeHaiApiDtos.ChatGptBusinessPurchaseRequest.builder()
                .productId(productId != null ? productId.trim() : null)
                .emails(emails != null ? emails : List.of())
                .idempotencyKey(normalizeIdempotencyKey(idempotencyKey))
                .build();
        return executePost(config.getBaseUrl(), plainKey, timeoutMs,
                "/api/telegram-buyer/chatgpt-business/orders", body, LeHaiApiDtos.ChatGptBusinessOrderResponse.class);
    }

    public SupplierApiClient.HttpCallResult<LeHaiApiDtos.ChatGptBusinessOrderResponse> getChatGptBusinessOrder(
            SupplierConfig config, String orderCode) {
        String plainKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        String encoded = URLEncoder.encode(orderCode != null ? orderCode.trim() : "", StandardCharsets.UTF_8);
        return executeGet(config.getBaseUrl(), plainKey, timeoutMs,
                "/api/telegram-buyer/chatgpt-business/orders/" + encoded,
                LeHaiApiDtos.ChatGptBusinessOrderResponse.class, false);
    }

    public static SupplierApiDtos.BalanceResponse normalizeBalance(LeHaiApiDtos.BalanceResponse raw) {
        SupplierApiDtos.BalanceResponse normalized = new SupplierApiDtos.BalanceResponse();
        normalized.setSuccess(true);

        String currency = raw.getWalletCurrency() != null && !raw.getWalletCurrency().isBlank()
                ? raw.getWalletCurrency().trim().toUpperCase(Locale.ROOT)
                : "VND";
        String walletStatus = raw.getWalletStatus() != null && !raw.getWalletStatus().isBlank()
                ? raw.getWalletStatus().trim()
                : "active";
        normalized.setUsername("LeHaiPremium (" + currency + " • " + walletStatus + ")");

        if ("USD".equals(currency) || "USDT".equals(currency)) {
            normalized.setBalanceUsdt(raw.getBalance());
        } else {
            normalized.setBalanceVnd(raw.getBalance());
        }
        return normalized;
    }

    public static List<SupplierApiDtos.RemoteProduct> normalizeProducts(
            List<LeHaiApiDtos.BuyerProduct> items, BigDecimal fallbackUsdRate) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<SupplierApiDtos.RemoteProduct> result = new ArrayList<>(items.size());
        for (LeHaiApiDtos.BuyerProduct item : items) {
            if (item == null || item.getId() == null || item.getId().isBlank()) {
                continue;
            }
            SupplierApiDtos.RemoteProduct rp = new SupplierApiDtos.RemoteProduct();
            rp.setExternalProductKey(item.getId().trim());

            String name = pickText(item.getProductNameRaw(), item.getProductName(), item.getId().trim());
            rp.setName(name);
            rp.setDescription(pickText(item.getDescriptionRaw(), item.getDescription(), null));

            int stock = (item.getStats() != null && item.getStats().getAvailable() != null)
                    ? Math.max(0, item.getStats().getAvailable())
                    : 0;
            rp.setStock(stock);

            String walletCurrency = item.getWalletCurrency() != null
                    ? item.getWalletCurrency().trim().toUpperCase(Locale.ROOT)
                    : "VND";
            BigDecimal baseWalletPrice = item.getWalletPricing() != null ? item.getWalletPricing() : item.getPricing();
            BigDecimal priceVnd = null;
            BigDecimal priceUsdt = item.getUsdPricing();
            if ("USD".equals(walletCurrency) || "USDT".equals(walletCurrency)) {
                if (baseWalletPrice != null) {
                    priceUsdt = baseWalletPrice;
                }
                if (priceUsdt != null && fallbackUsdRate != null && fallbackUsdRate.signum() > 0) {
                    priceVnd = priceUsdt.multiply(fallbackUsdRate).setScale(0, RoundingMode.CEILING);
                }
            } else {
                priceVnd = baseWalletPrice;
            }
            rp.setPriceVnd(priceVnd);
            rp.setPriceUsdt(priceUsdt);

            applyBulkPromotionDiscount(item.getPromotions(), priceVnd, rp);

            String purchaseType = item.getPurchaseType() != null && !item.getPurchaseType().isBlank()
                    ? item.getPurchaseType().trim().toLowerCase(Locale.ROOT)
                    : "instant";
            boolean reqEmails = Boolean.TRUE.equals(item.getRequiresCustomerEmails())
                    || "chatgpt_business".equalsIgnoreCase(purchaseType);
            boolean reqEmail = Boolean.TRUE.equals(item.getRequiresCustomerEmail());
            boolean manualOnly = !reqEmails && Boolean.TRUE.equals(item.getRequiresSlotMonths());

            rp.setPurchaseType(reqEmails ? "chatgpt_business" : purchaseType);
            rp.setRequiresCustomerEmail(reqEmail);
            rp.setRequiresCustomerEmails(reqEmails);
            rp.setManualUpgrade(manualOnly);

            if (reqEmails) {
                rp.setResellerNotes("ChatGPT Business (mời danh sách email tự động & poll kết quả)");
            } else if (reqEmail) {
                rp.setResellerNotes("Sản phẩm giao ngay yêu cầu 1 email khách (customer_email)");
            } else if (manualOnly) {
                rp.setResellerNotes("Sản phẩm yêu cầu tham số slot_months (chưa hỗ trợ tự động)");
            }
            result.add(rp);
        }
        return result;
    }

    private static void applyBulkPromotionDiscount(
            List<Map<String, Object>> promotions, BigDecimal priceVnd, SupplierApiDtos.RemoteProduct rp) {
        if (promotions == null || promotions.isEmpty() || priceVnd == null || priceVnd.signum() <= 0) {
            return;
        }
        Integer bestMinQty = null;
        BigDecimal bestPercent = null;
        for (Map<String, Object> promo : promotions) {
            if (promo == null) continue;
            Integer minQty = toInteger(promo.get("minQty"));
            BigDecimal percent = toBigDecimal(promo.get("percent"));
            if (minQty != null && minQty > 1 && percent != null
                    && percent.signum() > 0 && percent.compareTo(BigDecimal.valueOf(100)) < 0) {
                if (bestMinQty == null || minQty < bestMinQty) {
                    bestMinQty = minQty;
                    bestPercent = percent;
                }
            }
        }
        if (bestMinQty != null && bestPercent != null) {
            BigDecimal multiplier = BigDecimal.valueOf(100).subtract(bestPercent)
                    .divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
            rp.setDiscountThreshold(bestMinQty);
            rp.setDiscountPriceVnd(priceVnd.multiply(multiplier).setScale(0, RoundingMode.HALF_UP));
        }
    }

    public static List<String> formatDeliveredAccounts(List<LeHaiApiDtos.DeliveredAccount> accounts) {
        if (accounts == null || accounts.isEmpty()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>(accounts.size());
        for (LeHaiApiDtos.DeliveredAccount acc : accounts) {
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
            if (!parts.isEmpty()) {
                lines.add(String.join(" | ", parts));
            }
        }
        return lines;
    }

    public static String extractErrorCode(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return null;
        }
        try {
            JsonNode root = new ObjectMapper().readTree(rawBody);
            if (root.has("errorCode") && root.get("errorCode").isTextual()) {
                return root.get("errorCode").asText();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static boolean isRetryableErrorCode(String errorCode) {
        if (errorCode == null || errorCode.isBlank()) {
            return false;
        }
        String upper = errorCode.trim().toUpperCase(Locale.ROOT);
        return "PURCHASE_IN_PROGRESS".equals(upper)
                || "PURCHASE_TEMPORARILY_UNAVAILABLE".equals(upper)
                || "RATE_LIMIT_EXCEEDED".equals(upper);
    }

    static String normalizeIdempotencyKey(String rawKey) {
        String clean = rawKey == null ? "" : rawKey.trim().replaceAll("[^A-Za-z0-9._:-]", "");
        if (clean.length() < 8) {
            clean = "botshop-" + clean + "-" + UUID.randomUUID().toString().substring(0, 8);
        }
        if (clean.length() > 128) {
            clean = clean.substring(0, 128);
        }
        return clean;
    }

    private <T> SupplierApiClient.HttpCallResult<T> executeGet(
            String baseUrl, String plainApiKey, int timeoutMs, String path, Class<T> responseType, boolean honorCooldown) {
        long nowMs = System.currentTimeMillis();
        if (honorCooldown) {
            long remSec = remainingCooldownSeconds(nowMs);
            if (remSec > 0) {
                return new SupplierApiClient.HttpCallResult<>(429, null, null,
                        "LeHaiPremium tạm nghỉ rate-limit (" + remSec + "s)", false);
            }
        }
        try {
            String fullUrl = normalizeBaseUrl(baseUrl) + path;
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(fullUrl))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Accept", "application/json")
                    .header("User-Agent", "BotShop-LeHaiClient/1.0")
                    .GET();
            if (plainApiKey != null && !plainApiKey.isBlank()) {
                reqBuilder.header("X-API-Key", plainApiKey.trim());
            }
            HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
            return parseResponse(response, responseType);
        } catch (Exception e) {
            log.warn("LeHaiPremium GET {} thất bại: {}", path, e.getMessage());
            return new SupplierApiClient.HttpCallResult<>(0, null, null, e.getMessage(), true);
        }
    }

    private <T> SupplierApiClient.HttpCallResult<T> executePost(
            String baseUrl, String plainApiKey, int timeoutMs, String path, Object body, Class<T> responseType) {
        try {
            String fullUrl = normalizeBaseUrl(baseUrl) + path;
            String json = objectMapper.writeValueAsString(body);
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(fullUrl))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("User-Agent", "BotShop-LeHaiClient/1.0")
                    .POST(HttpRequest.BodyPublishers.ofString(json));
            if (plainApiKey != null && !plainApiKey.isBlank()) {
                reqBuilder.header("X-API-Key", plainApiKey.trim());
            }
            HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
            return parseResponse(response, responseType);
        } catch (Exception e) {
            log.warn("LeHaiPremium POST {} thất bại: {}", path, e.getMessage());
            return new SupplierApiClient.HttpCallResult<>(0, null, null, e.getMessage(), true);
        }
    }

    private <T> SupplierApiClient.HttpCallResult<T> parseResponse(HttpResponse<String> response, Class<T> responseType) {
        int code = response.statusCode();
        String raw = response.body();
        String headerErrCode = response.headers().firstValue("X-Error-Code").orElse(null);

        if (code == 429) {
            long retryAfter = extractRetryAfterSeconds(response);
            cooldownUntilMs.accumulateAndGet(System.currentTimeMillis() + retryAfter * 1000L, Math::max);
            String msg = parseErrorMessage(raw, headerErrCode);
            return new SupplierApiClient.HttpCallResult<>(429, null, raw,
                    msg != null ? msg : ("LeHaiPremium HTTP 429 (chờ " + retryAfter + "s)"), false);
        }
        if (code >= 200 && code < 300) {
            try {
                T parsed = objectMapper.readValue(raw, responseType);
                return new SupplierApiClient.HttpCallResult<>(code, parsed, raw, null, false);
            } catch (Exception e) {
                log.warn("Không parse được JSON từ LeHaiPremium (HTTP {}): {}", code, e.getMessage());
                return new SupplierApiClient.HttpCallResult<>(code, null, raw, "JSON không hợp lệ từ LeHaiPremium", false);
            }
        }
        String err = parseErrorMessage(raw, headerErrCode);
        if (err == null || err.isBlank()) {
            err = "HTTP " + code;
        }
        return new SupplierApiClient.HttpCallResult<>(code, null, raw, err, false);
    }

    private long remainingCooldownSeconds(long nowMs) {
        long diff = cooldownUntilMs.get() - nowMs;
        return diff > 0 ? (diff + 999L) / 1000L : 0L;
    }

    private static long extractRetryAfterSeconds(HttpResponse<String> response) {
        Optional<String> header = response.headers().firstValue("Retry-After");
        if (header.isPresent()) {
            try {
                long sec = Long.parseLong(header.get().trim());
                if (sec > 0) {
                    return Math.min(sec, 3600L);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return 15L;
    }

    private String parseErrorMessage(String raw, String fallbackCode) {
        if (raw == null || raw.isBlank()) {
            return formatError(fallbackCode, null);
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            String errorCode = root.has("errorCode") && root.get("errorCode").isTextual()
                    ? root.get("errorCode").asText()
                    : fallbackCode;
            String detail = root.has("detail") && root.get("detail").isTextual()
                    ? root.get("detail").asText()
                    : null;
            if ((detail == null || detail.isBlank()) && root.has("message") && root.get("message").isTextual()) {
                detail = root.get("message").asText();
            }
            return formatError(errorCode, detail);
        } catch (Exception ignored) {
            return formatError(fallbackCode, null);
        }
    }

    private static String formatError(String errorCode, String detail) {
        String code = errorCode != null && !errorCode.isBlank() ? errorCode.trim() : null;
        String msg = detail != null && !detail.isBlank() ? detail.trim() : null;
        if ("CHANNEL_MEMBERSHIP_REQUIRED".equalsIgnoreCase(code)) {
            String hint = "Tài khoản Telegram gắn API Key cần tham gia kênh @lehaipreshopnoti";
            return msg != null ? ("[CHANNEL_MEMBERSHIP_REQUIRED] " + msg + " — " + hint) : hint;
        }
        if (code != null && msg != null) {
            return "[" + code + "] " + msg;
        }
        return msg != null ? msg : code;
    }

    private static String pickText(String rawPreferred, String fallback, String defaultVal) {
        if (rawPreferred != null && !rawPreferred.isBlank()) {
            return rawPreferred.trim();
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback.trim();
        }
        return defaultVal;
    }

    private static Integer toInteger(Object value) {
        if (value instanceof Number n) return n.intValue();
        if (value instanceof String s && !s.isBlank()) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private static BigDecimal toBigDecimal(Object value) {
        if (value instanceof BigDecimal bd) return bd;
        if (value instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        if (value instanceof String s && !s.isBlank()) {
            try { return new BigDecimal(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private String decryptKey(SupplierConfig config) {
        if (config == null || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            throw new IllegalStateException("Chưa cấu hình API Key nguồn LeHaiPremium");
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
