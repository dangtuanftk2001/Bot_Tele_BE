package com.botshop.supplier.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * DTOs matching LeHai Premium Buyer API v1.5.0 (https://api.lehaipremium.me/openapi.json).
 */
public final class LeHaiApiDtos {

    private LeHaiApiDtos() {
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BalanceResponse {
        private boolean success;
        private String lang;
        private String walletCurrency;
        private BigDecimal balance;
        private String balanceText;
        private String walletStatus;
        private String updatedAt;
        private String detail;
        private String errorCode;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductsResponse {
        private boolean success;
        private String lang;
        private String walletCurrency;
        private List<BuyerProduct> products;
        private String detail;
        private String errorCode;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BuyerStats {
        private Integer available;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BuyerProduct {
        @JsonProperty("_id")
        private String id;
        @JsonProperty("product_name")
        private String productName;
        @JsonProperty("product_name_raw")
        private String productNameRaw;
        private String icon;
        private BigDecimal pricing;
        private String description;
        @JsonProperty("description_raw")
        private String descriptionRaw;
        private String walletCurrency;
        private BigDecimal walletPricing;
        private String walletPricingText;
        private BigDecimal usdPricing;
        private Boolean isSlotProduct;
        private List<Object> slotDurations;
        private Boolean requiresCustomerEmail;
        private String purchaseType; // instant | chatgpt_business
        private String purchaseEndpoint;
        private Boolean requiresCustomerEmails;
        private Boolean asynchronousDelivery;
        private Boolean requiresSlotMonths;
        private Integer quantityFixed;
        private String slotPricingMode;
        private List<Map<String, Object>> promotions;
        private BuyerStats stats;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class PurchaseRequest {
        @JsonProperty("product_id")
        private String productId;
        private Integer quantity;
        @JsonProperty("customer_email")
        private String customerEmail;
        @JsonProperty("idempotency_key")
        private String idempotencyKey;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DeliveredAccount {
        private String productItemId;
        private String user;
        private String password;
        private String verifyEmail;
        private String deliveredAt;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PurchaseResponse {
        private boolean success;
        private String lang;
        private String walletCurrency;
        private String orderCode;
        private String productType;
        private Integer quantity;
        private Integer bonusQuantity;
        private Integer finalQuantity;
        private BigDecimal originalAmount;
        private BigDecimal discountPercent;
        private BigDecimal discountAmount;
        private BigDecimal amount;
        private String amountText;
        private BigDecimal balance;
        private String balanceText;
        private List<DeliveredAccount> deliveredAccounts;
        private String detail;
        private String errorCode;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ChatGptBusinessPurchaseRequest {
        @JsonProperty("product_id")
        private String productId;
        private List<String> emails;
        @JsonProperty("idempotency_key")
        private String idempotencyKey;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ChatGptBusinessInvitation {
        private String email;
        private String status; // pending | invited | manual_review | failed
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ChatGptBusinessOrderResponse {
        private boolean success;
        private String orderCode;
        private String productType;
        private Integer quantity;
        private List<String> emails;
        private String status; // processing | completed | manual_review | refunded | failed
        private Boolean terminal;
        private String message;
        private String walletCurrency;
        private BigDecimal amount;
        private String amountText;
        private BigDecimal balance;
        private String balanceText;
        private String statusUrl;
        private String createdAt;
        private String updatedAt;
        private List<ChatGptBusinessInvitation> invitations;
        private String detail;
        private String errorCode;
    }
}
