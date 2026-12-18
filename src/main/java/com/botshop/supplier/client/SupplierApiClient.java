package com.botshop.supplier.client;

import com.botshop.common.security.CryptoService;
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
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class SupplierApiClient {

    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public record HttpCallResult<T>(int statusCode, T body, String rawBody, String errorMessage, boolean transportUncertain) {
        public boolean is2xx() {
            return statusCode >= 200 && statusCode < 300;
        }
    }

    public HttpCallResult<SupplierApiDtos.BalanceResponse> getBalance(SupplierConfig config) {
        return get(config, "/api/balance", SupplierApiDtos.BalanceResponse.class);
    }

    public HttpCallResult<SupplierApiDtos.BalanceResponse> getBalanceWithPlainKey(String baseUrl, String plainApiKey, int timeoutMs) {
        return executeGet(baseUrl, plainApiKey, timeoutMs, "/api/balance", SupplierApiDtos.BalanceResponse.class);
    }

    public HttpCallResult<SupplierApiDtos.ProductsResponse> getProducts(SupplierConfig config) {
        return get(config, "/api/products", SupplierApiDtos.ProductsResponse.class);
    }

    public HttpCallResult<SupplierApiDtos.BuyResponse> buyProductVnd(SupplierConfig config, Long externalProductId, int quantity) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("product_id", externalProductId);
        payload.put("quantity", quantity);
        payload.put("currency", "vnd");
        return post(config, "/api/buy", payload, SupplierApiDtos.BuyResponse.class);
    }

    public HttpCallResult<SupplierApiDtos.BuffCheckResponse> checkBuffOrder(SupplierConfig config, String ordersText) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orders_text", ordersText);
        return post(config, "/api/buff/check", payload, SupplierApiDtos.BuffCheckResponse.class);
    }

    public HttpCallResult<SupplierApiDtos.BuffOrderResponse> placeBuffOrderVnd(SupplierConfig config, String ordersText) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orders_text", ordersText);
        payload.put("currency", "vnd");
        return post(config, "/api/buff/order", payload, SupplierApiDtos.BuffOrderResponse.class);
    }

    public HttpCallResult<SupplierApiDtos.BuffStatusResponse> getBuffStatus(SupplierConfig config, String batchId) {
        String encoded = URLEncoder.encode(batchId, StandardCharsets.UTF_8);
        return get(config, "/api/buff/status?batch_id=" + encoded, SupplierApiDtos.BuffStatusResponse.class);
    }

    private <T> HttpCallResult<T> get(SupplierConfig config, String path, Class<T> responseType) {
        String apiKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        return executeGet(config.getBaseUrl(), apiKey, timeoutMs, path, responseType);
    }

    private <T> HttpCallResult<T> post(SupplierConfig config, String path, Object payload, Class<T> responseType) {
        String apiKey = decryptKey(config);
        int timeoutMs = resolveTimeout(config);
        return executePost(config.getBaseUrl(), apiKey, timeoutMs, path, payload, responseType);
    }

    private <T> HttpCallResult<T> executeGet(String baseUrl, String apiKey, int timeoutMs, String path, Class<T> responseType) {
        if (apiKey == null || apiKey.isBlank()) {
            return new HttpCallResult<>(0, null, null, "Chưa cấu hình API Key nguồn hàng", false);
        }
        try {
            String url = normalizeBaseUrl(baseUrl) + path;
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("X-API-Key", apiKey)
                    .header("Accept", "application/json")
                    .header("Accept-Language", "vi-VN,vi;q=0.9")
                    .GET()
                    .build();
            return sendAndParse(request, responseType);
        } catch (Exception e) {
            log.warn("Supplier GET {} failed: {}", path, e.getMessage());
            return new HttpCallResult<>(0, null, null, e.getMessage(), true);
        }
    }

    private <T> HttpCallResult<T> executePost(String baseUrl, String apiKey, int timeoutMs, String path, Object payload, Class<T> responseType) {
        if (apiKey == null || apiKey.isBlank()) {
            return new HttpCallResult<>(0, null, null, "Chưa cấu hình API Key nguồn hàng", false);
        }
        try {
            String url = normalizeBaseUrl(baseUrl) + path;
            String json = objectMapper.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("X-API-Key", apiKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("Accept-Language", "vi-VN,vi;q=0.9")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            return sendAndParse(request, responseType);
        } catch (Exception e) {
            log.warn("Supplier POST {} failed: {}", path, e.getMessage());
            return new HttpCallResult<>(0, null, null, e.getMessage(), true);
        }
    }

    private <T> HttpCallResult<T> sendAndParse(HttpRequest request, Class<T> responseType) throws Exception {
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int status = response.statusCode();
        String raw = response.body();
        T parsed = null;
        String error = null;
        if (raw != null && !raw.isBlank()) {
            try {
                parsed = objectMapper.readValue(raw, responseType);
            } catch (Exception parseEx) {
                log.debug("Failed to parse supplier response (status={}): {}", status, parseEx.getMessage());
                error = "Phản hồi từ API nguồn không hợp lệ (HTTP " + status + ")";
            }
        }
        if (error == null && status >= 400) {
            error = extractErrorField(raw, status);
        }
        return new HttpCallResult<>(status, parsed, raw, error, false);
    }

    private String extractErrorField(String raw, int status) {
        if (raw != null && !raw.isBlank()) {
            try {
                var node = objectMapper.readTree(raw);
                if (node.has("error") && !node.get("error").isNull()) {
                    return node.get("error").asText();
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
            return "https://tunvnmmo.duckdns.org";
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
