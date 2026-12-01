package com.botshop.supplier.dto;

import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public final class SupplierAdminDtos {

    private SupplierAdminDtos() {
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SupplierConfigResponse {
        private Long id;
        private String name;
        private String providerType;
        private String baseUrl;
        private boolean apiKeyConfigured;
        private String maskedApiKey;
        private Boolean isActive;
        private Integer timeoutMs;
        private Integer syncIntervalSeconds;
        private Boolean restockBroadcastEnabled;
        private Integer restockCooldownMinutes;
        private String restockBroadcastTemplate;
        private String priceIncreaseGuard;
        private String defaultPricingMode;
        private BigDecimal defaultMarkupValue;
        private BigDecimal defaultMinProfit;
        private Integer roundingStep;
        private BigDecimal lowBalanceThresholdVnd;
        private BigDecimal lastBalanceVnd;
        private BigDecimal lastBalanceUsdt;
        private BigDecimal lastUsdtVndRate;
        private String lastRemoteUsername;
        private LocalDateTime lastBalanceCheckedAt;
        private Boolean buffEnabled;
        private Long buffCategoryId;
        private String buffPriceLabel;
        private BigDecimal buffUnitCostVnd;
        private LocalDateTime buffCostSyncedAt;
        private BigDecimal buffAutoUnitSellPriceVnd;
        private String buffAutoPriceLabel;
        private String buffPricingMode;
        private BigDecimal buffMarkupValue;
        private BigDecimal buffMinProfit;
        private Integer buffRoundingStep;
        private long linkedProductCount;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SupplierConfigUpdateRequest {
        private String name;
        private String baseUrl;
        private String apiKey;
        private Boolean clearApiKey;
        private Boolean isActive;
        private Integer timeoutMs;
        private Integer syncIntervalSeconds;
        private Boolean restockBroadcastEnabled;
        private Integer restockCooldownMinutes;
        private String restockBroadcastTemplate;
        private String priceIncreaseGuard;
        private String defaultPricingMode;
        private BigDecimal defaultMarkupValue;
        private BigDecimal defaultMinProfit;
        private Integer roundingStep;
        private BigDecimal lowBalanceThresholdVnd;
        private Boolean buffEnabled;
        private Long buffCategoryId;
        private String buffPriceLabel;
        private String buffPricingMode;
        private BigDecimal buffMarkupValue;
        private BigDecimal buffMinProfit;
        private Integer buffRoundingStep;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CreateSupplierRequest {
        private String name;
        private String providerType;
        private String baseUrl;
        private String apiKey;
        private Boolean isActive;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TestConnectionRequest {
        private String baseUrl;
        private String apiKey;
        private String providerType;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TestConnectionResponse {
        private boolean success;
        private String message;
        private String username;
        private BigDecimal balanceVnd;
        private BigDecimal balanceUsdt;
        private BigDecimal usdtVnd;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RemoteProductView {
        private String itemKey;
        private Long externalProductId;
        private String externalProductKey;
        private String externalVariantKey;
        private String name;
        private BigDecimal priceVnd;
        private BigDecimal priceUsdt;
        private Integer discountThreshold;
        private BigDecimal discountPriceVnd;
        private Integer stock;
        private String description;
        private String thumbnail;
        private String deliveryInstructions;
        private String resellerNotes;
        private boolean manualUpgrade;
        private String purchaseType;
        private boolean requiresCustomerEmail;
        private boolean requiresCustomerEmails;
        private BigDecimal suggestedSellPriceVnd;
        private Long linkedProductId;
        private String linkedProductName;
        private BigDecimal linkedSellPriceVnd;
        private Integer linkedProductCount;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ImportRemoteProductsRequest {
        private Long categoryId;
        private List<Long> externalProductIds;
        private List<String> externalKeys;
        private String pricingMode;
        private BigDecimal markupValue;
        private BigDecimal minProfit;
        private Boolean isActive;
        private Boolean allowDuplicate;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ImportRemoteProductsResponse {
        private int importedCount;
        private int skippedCount;
        private List<String> importedNames;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SyncNowResponse {
        private int syncedProducts;
        private int updatedPrices;
        private BigDecimal balanceVnd;
        private String error;
    }
}
