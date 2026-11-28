package com.botshop.supplier.client;

import com.botshop.common.security.CryptoService;
import com.botshop.supplier.dto.QuangTrucApiDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;

/**
 * HTTP Client cho Quang Truc Seller API v1.2.0 (https://api.quangtruc.me).
 * Xác thực qua header {@code X-API-Key}, giới hạn 3 req/s mỗi key (tự giãn 360ms & tôn trọng Retry-After).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QuangTrucApiClient {

    public static final String PROVIDER_TYPE = "QUANGTRUC";
    public static final String DEFAULT_BASE_URL = "https://api.quangtruc.me";
    public static final int MAX_EMAILS_PER_ORDER = 20;
    public static final Set<Integer> ALLOWED_RENEW_MONTHS = Set.of(1, 3, 6);

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$");
    private static final long MIN_REQUEST_INTERVAL_MS = 360L; // < 3 req/s mỗi key

    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private long lastRequestAtMs = 0L;
    private long cooldownUntilMs = 0L;

    public SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getBalance(SupplierConfig config) {
        return getBalanceWithPlainKey(config.getBaseUrl(), decryptKey(config), resolveTimeout(config));
    }

    public SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> getBalanceWithPlainKey(
            String baseUrl, String plainApiKey, int timeoutMs) {
        SupplierApiClient.HttpCallResult<QuangTrucApiDtos.MeResponse> res =
                executeGet(baseUrl, plainApiKey, timeoutMs, "/api/v1/me", QuangTrucApiDtos.MeResponse.class);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess()) {
            return new SupplierApiClient.HttpCallResult<>(
                    res.statusCode(), null, res.rawBody(), res.errorMessage(), res.transportUncertain());
        }
        QuangTrucApiDtos.MeResponse me = res.body();
        SupplierApiDtos.BalanceResponse normalized = new SupplierApiDtos.BalanceResponse();
        normalized.setSuccess(true);
        normalized.setUsername(me.resolveDisplayName());
        normalized.setBalanceVnd(me.getWalletBalanceVnd());
        normalized.setBalanceUsdt(me.getWalletBalanceUsdt());
        normalized.setUsdtVnd(me.getUsdtRate());
        return new SupplierApiClient.HttpCallResult<>(res.statusCode(), normalized, res.rawBody(), null, false);
    }

    public SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> getProductsNormalized(SupplierConfig config) {
        SupplierApiClient.HttpCallResult<QuangTrucApiDtos.ProductsResponse> res =
                executeGet(config.getBaseUrl(), decryptKey(config), resolveTimeout(config),
                        "/api/v1/products", QuangTrucApiDtos.ProductsResponse.class);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess()) {
            return new SupplierApiClient.HttpCallResult<>(
                    res.statusCode(), null, res.rawBody(), res.errorMessage(), res.transportUncertain());
        }
        List<SupplierApiDtos.RemoteProduct> mapped = mapServicesToRemoteProducts(res.body().getServices());
        return new SupplierApiClient.HttpCallResult<>(res.statusCode(), mapped, res.rawBody(), null, false);
    }

    public SupplierApiClient.HttpCallResult<QuangTrucApiDtos.CreateOrderResponse> createOrder(
            SupplierConfig config, String serviceId, List<String> emails, String idempotencyKey) {
        String safeIdem = sanitizeIdempotencyKey("ORD", idempotencyKey);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("service_id", serviceId);
        payload.put("emails", emails);
        payload.put("idempotency_key", safeIdem);
        return executePost(config.getBaseUrl(), decryptKey(config), resolveTimeout(config),
                "/api/v1/orders", payload, safeIdem, QuangTrucApiDtos.CreateOrderResponse.class);
    }

    public SupplierApiClient.HttpCallResult<QuangTrucApiDtos.OrderDetailResponse> getOrderDetail(
            SupplierConfig config, String remoteOrderId) {
        String encoded = URLEncoder.encode(remoteOrderId.trim(), StandardCharsets.UTF_8);
        return executeGet(config.getBaseUrl(), decryptKey(config), resolveTimeout(config),
                "/api/v1/orders/" + encoded, QuangTrucApiDtos.OrderDetailResponse.class);
    }

    public SupplierApiClient.HttpCallResult<QuangTrucApiDtos.CustomersResponse> getCustomers(
            SupplierConfig config, String statusFilter, int page, int limit) {
        int safePage = Math.max(1, page);
        int safeLimit = Math.max(1, Math.min(limit, 200));
        StringBuilder path = new StringBuilder("/api/v1/customers?page=").append(safePage)
                .append("&limit=").append(safeLimit);
        if (statusFilter != null && !statusFilter.isBlank()) {
            path.append("&status=").append(URLEncoder.encode(statusFilter.trim(), StandardCharsets.UTF_8));
        }
        return executeGet(config.getBaseUrl(), decryptKey(config), resolveTimeout(config),
                path.toString(), QuangTrucApiDtos.CustomersResponse.class);
    }

    /**
     * Tìm 1 tài khoản theo email hoặc remote orderId (quét tối đa 5 trang = 1000 tài khoản).
     */
    public QuangTrucApiDtos.CustomerSeat findCustomerSeat(SupplierConfig config, String remoteOrderId, String email) {
        String normOrderId = remoteOrderId != null && !remoteOrderId.isBlank() ? remoteOrderId.trim() : null;
        String normEmail = email != null && !email.isBlank() ? email.trim().toLowerCase(Locale.ROOT) : null;
        if (normOrderId == null && normEmail == null) return null;

        QuangTrucApiDtos.CustomerSeat emailFallback = null;
        for (int page = 1; page <= 5; page++) {
            SupplierApiClient.HttpCallResult<QuangTrucApiDtos.CustomersResponse> res =
                    getCustomers(config, null, page, 200);
            if (!res.is2xx() || res.body() == null || !res.body().isSuccess() || res.body().getCustomers() == null) {
                break;
            }
            for (QuangTrucApiDtos.CustomerSeat seat : res.body().getCustomers()) {
                if (seat == null) continue;
                if (normOrderId != null && normOrderId.equals(seat.getOrderId())) {
                    return seat;
                }
                if (normEmail != null && seat.getEmail() != null
                        && normEmail.equalsIgnoreCase(seat.getEmail().trim())) {
                    if (Boolean.TRUE.equals(seat.getRenewable())) {
                        return seat;
                    }
                    if (emailFallback == null) {
                        emailFallback = seat;
                    }
                }
            }
            Integer totalPages = res.body().getTotalPages();
            if (totalPages == null || page >= totalPages) {
                break;
            }
        }
        return emailFallback;
    }

    public SupplierApiClient.HttpCallResult<QuangTrucApiDtos.RenewResponse> renewAccount(
            SupplierConfig config, String remoteOrderId, String email, int months, String idempotencyKey) {
        String safeIdem = sanitizeIdempotencyKey("REN", idempotencyKey);
        Map<String, Object> payload = new LinkedHashMap<>();
        if (remoteOrderId != null && !remoteOrderId.isBlank()) {
            payload.put("order_id", remoteOrderId.trim());
        } else if (email != null && !email.isBlank()) {
            payload.put("email", email.trim().toLowerCase(Locale.ROOT));
        }
        payload.put("months", months);
        payload.put("idempotency_key", safeIdem);
        return executePost(config.getBaseUrl(), decryptKey(config), resolveTimeout(config),
                "/api/v1/renew", payload, safeIdem, QuangTrucApiDtos.RenewResponse.class);
    }

    public static List<SupplierApiDtos.RemoteProduct> mapServicesToRemoteProducts(List<QuangTrucApiDtos.ServiceItem> services) {
        if (services == null || services.isEmpty()) return List.of();
        List<SupplierApiDtos.RemoteProduct> out = new ArrayList<>();
        for (QuangTrucApiDtos.ServiceItem s : services) {
            if (s == null || s.getServiceId() == null || s.getServiceId().isBlank()) continue;
            boolean orderable = Boolean.TRUE.equals(s.getOrderable());
            int stock = (orderable && s.getStock() != null) ? Math.max(0, s.getStock()) : 0;

            SupplierApiDtos.RemoteProduct rp = new SupplierApiDtos.RemoteProduct();
            rp.setExternalProductKey(s.getServiceId().trim());
            rp.setName(s.getName() != null && !s.getName().isBlank() ? s.getName().trim() : s.getServiceId().trim());
            rp.setPriceVnd(s.getPriceVnd());
            rp.setPriceUsdt(s.getPriceUsdt());
            rp.setStock(stock);
            StringBuilder desc = new StringBuilder();
            if (s.getTerm() != null && !s.getTerm().isBlank()) {
                desc.append("Thời hạn: ").append(s.getTerm().trim());
            }
            if ("invite".equalsIgnoreCase(s.getDelivery())) {
                if (!desc.isEmpty()) desc.append(" • ");
                desc.append("Giao tự động bằng lời mời vào Email của bạn (hỗ trợ gia hạn 1/3/6 tháng).");
            }
            rp.setDescription(desc.isEmpty() ? null : desc.toString());
            rp.setDeliveryInstructions("Kiểm tra hộp thư đến (và mục Spam/Quảng cáo) của Email đã đăng ký để chấp nhận lời mời vào ChatGPT Business.");
            rp.setManualUpgrade(false);
            out.add(rp);
        }
        return out;
    }

    public static boolean isValidEmail(String raw) {
        return raw != null && EMAIL_PATTERN.matcher(raw.trim()).matches();
    }

    public record ParsedEmails(List<String> validEmails, List<String> invalidTokens) {}

    public static ParsedEmails parseEmails(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return new ParsedEmails(List.of(), List.of());
        }
        String[] tokens = rawText.trim().split("[\\s,;]+");
        LinkedHashSet<String> valid = new LinkedHashSet<>();
        List<String> invalid = new ArrayList<>();
        for (String tok : tokens) {
            String trimmed = tok.trim();
            if (trimmed.isEmpty()) continue;
            if (isValidEmail(trimmed)) {
                valid.add(trimmed.toLowerCase(Locale.ROOT));
            } else {
                invalid.add(trimmed);
            }
        }
        return new ParsedEmails(new ArrayList<>(valid), invalid);
    }

    public static List<String> splitStoredEmails(String stored) {
        if (stored == null || stored.isBlank()) return List.of();
        return parseEmails(stored).validEmails();
    }

    /**
     * QuangTruc yêu cầu idempotency_key khớp regex {@code ^[A-Za-z0-9-]{8,64}$}.
     */
    public static String sanitizeIdempotencyKey(String prefix, String raw) {
        String cleanPrefix = (prefix != null ? prefix : "QT").replaceAll("[^A-Za-z0-9-]", "");
        String cleanRaw = (raw != null ? raw : UUID.randomUUID().toString()).replaceAll("[^A-Za-z0-9-]", "-");
        String candidate = cleanPrefix + "-" + cleanRaw;
        if (candidate.length() < 8) {
            candidate = candidate + "-00000000";
        }
        if (candidate.length() > 64) {
            candidate = candidate.substring(0, 64);
        }
        return candidate;
    }

    private <T> SupplierApiClient.HttpCallResult<T> executeGet(
            String baseUrl, String apiKey, int timeoutMs, String path, Class<T> responseType) {
        if (apiKey == null || apiKey.isBlank()) {
            return new SupplierApiClient.HttpCallResult<>(0, null, null, "Chưa cấu hình API Key nguồn hàng", false);
        }
        paceRequest();
        try {
            String url = normalizeBaseUrl(baseUrl) + path;
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("X-API-Key", apiKey)
                    .header("User-Agent", "BotShop/1.0")
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            return sendAndParse(request, responseType);
        } catch (Exception e) {
            log.warn("QuangTruc GET {} failed: {}", path, e.getMessage());
            return new SupplierApiClient.HttpCallResult<>(0, null, null, e.getMessage(), true);
        }
    }

    private <T> SupplierApiClient.HttpCallResult<T> executePost(
            String baseUrl, String apiKey, int timeoutMs, String path, Object payload,
            String idempotencyKey, Class<T> responseType) {
        if (apiKey == null || apiKey.isBlank()) {
            return new SupplierApiClient.HttpCallResult<>(0, null, null, "Chưa cấu hình API Key nguồn hàng", false);
        }
        paceRequest();
        try {
            String url = normalizeBaseUrl(baseUrl) + path;
            String json = objectMapper.writeValueAsString(payload);
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("X-API-Key", apiKey)
                    .header("User-Agent", "BotShop/1.0")
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json");
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                builder.header("Idempotency-Key", idempotencyKey);
            }
            HttpRequest request = builder
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            return sendAndParse(request, responseType);
        } catch (Exception e) {
            log.warn("QuangTruc POST {} failed: {}", path, e.getMessage());
            return new SupplierApiClient.HttpCallResult<>(0, null, null, e.getMessage(), true);
        }
    }

    private synchronized void paceRequest() {
        long now = System.currentTimeMillis();
        long waitMs = 0L;
        if (now < cooldownUntilMs) {
            waitMs = Math.min(cooldownUntilMs - now, 5_000L);
        }
        long sinceLast = now - lastRequestAtMs;
        if (sinceLast < MIN_REQUEST_INTERVAL_MS) {
            waitMs = Math.max(waitMs, MIN_REQUEST_INTERVAL_MS - sinceLast);
        }
        if (waitMs > 0) {
            try {
                Thread.sleep(waitMs);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
        lastRequestAtMs = System.currentTimeMillis();
    }

    private <T> SupplierApiClient.HttpCallResult<T> sendAndParse(HttpRequest request, Class<T> responseType) throws Exception {
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int status = response.statusCode();
        String raw = response.body();

        if (status == 429) {
            long retryAfterSec = response.headers().firstValue("Retry-After")
                    .map(v -> {
                        try {
                            return Math.max(1L, Math.min(Long.parseLong(v.trim()), 30L));
                        } catch (NumberFormatException ignored) {
                            return 2L;
                        }
                    })
                    .orElse(2L);
            synchronized (this) {
                cooldownUntilMs = Math.max(cooldownUntilMs, System.currentTimeMillis() + retryAfterSec * 1000L);
            }
        }

        T parsed = null;
        String error = null;
        if (raw != null && !raw.isBlank()) {
            try {
                parsed = objectMapper.readValue(raw, responseType);
            } catch (Exception parseEx) {
                log.debug("Failed to parse QuangTruc response (status={}): {}", status, parseEx.getMessage());
                if (status >= 200 && status < 300) {
                    error = "Phản hồi từ API QuangTruc không hợp lệ (HTTP " + status + ")";
                }
            }
        }
        if (error == null && status >= 400) {
            error = extractErrorMessage(raw, status);
        }
        return new SupplierApiClient.HttpCallResult<>(status, parsed, raw, error, false);
    }

    private String extractErrorMessage(String raw, int status) {
        if (raw != null && !raw.isBlank()) {
            try {
                var node = objectMapper.readTree(raw);
                String err = node.path("error").asText(null);
                String code = node.path("code").asText(null);
                if (err != null && !err.isBlank()) {
                    return (code != null && !code.isBlank()) ? "[" + code + "] " + err : err;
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

    static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return DEFAULT_BASE_URL;
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.toLowerCase(Locale.ROOT).endsWith("/api/v1")) {
            trimmed = trimmed.substring(0, trimmed.length() - "/api/v1".length());
        }
        return trimmed;
    }
}
