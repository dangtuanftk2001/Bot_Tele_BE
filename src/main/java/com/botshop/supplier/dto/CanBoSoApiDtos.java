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

/**
 * DTO cho CanBoSo Buyer API v2.2.0 (https://canboso.com/api/swagger).
 */
public final class CanBoSoApiDtos {

    private CanBoSoApiDtos() {}

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Requester {
        private Long chatId;
        private String name;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BalanceResponse {
        private boolean success;
        private String lang;
        private String botSource;
        private String walletCurrency;
        private Requester requester;
        private BigDecimal balance;
        private BigDecimal balanceVnd;
        private BigDecimal balanceUsd;
        private String balanceText;
        private BigDecimal usdtBalance;
        private BigDecimal usdRate;
        private String updatedAt;
        private String message;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductsResponse {
        private boolean success;
        private String lang;
        private String walletCurrency;
        private List<ProductItem> products;
        private String message;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductPrice {
        private BigDecimal amount;
        private String currency;
        private String text;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductAvailability {
        private Integer available;
        private Integer sold;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductPromotion {
        private String type;
        private Integer minQty;
        private BigDecimal percent;
        private Integer bonusQty;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PurchaseRequirements {
        private Boolean customerEmail;
        private Boolean customerAccounts;
        private Boolean slotMonths;
        private Integer quantityFixed;
        private List<Integer> allowedMonths;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductItem {
        private String productId;
        private String name;
        private String description;
        private String image;
        private String emoji;
        private String productType; // account | slot | upgrade_account
        private ProductPrice price;
        private ProductAvailability availability;
        private List<ProductPromotion> promotions;
        private PurchaseRequirements purchaseRequirements;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class PurchaseRequest {
        private String key;
        @JsonProperty("product_id")
        private String productId;
        private Integer quantity;
        @JsonProperty("customer_email")
        private String customerEmail;
        @JsonProperty("customer_accounts")
        private List<String> customerAccounts;
        @JsonProperty("slot_months")
        private Integer slotMonths;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PurchaseOrderInfo {
        private String orderCode;
        private String status;
        private String productId;
        private String productName;
        private String productType;
        private Integer quantity;
        private Integer bonusQuantity;
        private Integer finalQuantity;
        private Integer slotMonths;
        private String customerEmail;
        private String fulfillmentStatus;
        private Boolean autoCompleted;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PurchasePaymentInfo {
        private BigDecimal amount;
        private String amountText;
        private BigDecimal originalAmount;
        private String originalAmountText;
        private BigDecimal discountPercent;
        private BigDecimal discountAmount;
        private String discountAmountText;
        private String currency;
        private BigDecimal balance;
        private String balanceText;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DeliveredAccount {
        private String user;
        private String password;
        private String verifyEmail;
        private String expiryText;
        private String otherInfo;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PurchaseDelivery {
        private List<DeliveredAccount> accounts;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PurchaseResponse {
        private boolean success;
        private String lang;
        private PurchaseOrderInfo order;
        private PurchasePaymentInfo payment;
        private PurchaseDelivery delivery;
        private String message;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OrderHistoryPayment {
        private BigDecimal amountVnd;
        private BigDecimal amountUsd;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OrderHistoryItem {
        private String orderCode;
        private String productName;
        private String status;
        private Integer quantity;
        private OrderHistoryPayment payment;
        private String createdAt;
        private String paidAt;
        private String deliveredAt;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OrderHistoryResponse {
        private boolean success;
        private List<OrderHistoryItem> orders;
        private String code;
        private String message;
    }
}
