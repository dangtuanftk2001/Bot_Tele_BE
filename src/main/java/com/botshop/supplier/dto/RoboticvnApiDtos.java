package com.botshop.supplier.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * DTOs matching Roboticvn Customer API v2.3.0 OpenAPI 3.0 specification.
 */
public final class RoboticvnApiDtos {

    private RoboticvnApiDtos() {
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DataEnvelope<T> {
        private T data;
        private PaginationMeta meta;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PaginationMeta {
        private Integer count;
        private Integer limit;
        private Integer offset;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Customer {
        @JsonProperty("first_name")
        private String firstName;
        @JsonProperty("last_name")
        private String lastName;

        public String fullName() {
            String f = firstName != null ? firstName.trim() : "";
            String l = lastName != null ? lastName.trim() : "";
            String joined = (f + " " + l).trim();
            return joined.isEmpty() ? null : joined;
        }
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class MeResponse {
        private Customer data;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BalanceResponse {
        private Map<String, BigDecimal> data;

        public BigDecimal getCurrencyAmount(String code) {
            if (data == null || code == null) return null;
            for (Map.Entry<String, BigDecimal> entry : data.entrySet()) {
                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(code)) {
                    return entry.getValue();
                }
            }
            return null;
        }
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductSummary {
        private String id;
        private String title;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductListResponse {
        private List<ProductSummary> data;
        private PaginationMeta meta;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductDetailResponse {
        private ProductDetail data;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductDetail {
        private String id;
        private String title;
        private String description;
        private String thumbnail;
        @JsonProperty("in_stock")
        private Boolean inStock;
        private List<ProductVariant> variants;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductVariant {
        private String id;
        private String title;
        private String description;
        @JsonProperty("delivery_instructions")
        private String deliveryInstructions;
        @JsonProperty("reseller_notes")
        private String resellerNotes;
        @JsonProperty("manual_upgrade")
        private Boolean manualUpgrade;
        private Map<String, BigDecimal> prices;
        @JsonProperty("in_stock")
        private Boolean inStock;
        @JsonProperty("available_quantity")
        private Integer availableQuantity;

        public BigDecimal getPrice(String currencyCode) {
            if (prices == null || currencyCode == null) return null;
            for (Map.Entry<String, BigDecimal> entry : prices.entrySet()) {
                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(currencyCode)) {
                    return entry.getValue();
                }
            }
            return null;
        }
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductQuoteResponse {
        private ProductQuote data;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductQuote {
        @JsonProperty("product_id")
        private String productId;
        @JsonProperty("variant_id")
        private String variantId;
        private Integer quantity;
        @JsonProperty("currency_code")
        private String currencyCode;
        @JsonProperty("unit_price")
        private BigDecimal unitPrice;
        private BigDecimal total;
        @JsonProperty("available_quantity")
        private Integer availableQuantity;
        @JsonProperty("can_purchase")
        private Boolean canPurchase;
        private Boolean realtime;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CheckoutResponse {
        private CheckoutData data;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CheckoutData {
        @JsonProperty("checkout_id")
        private String checkoutId;
        @JsonProperty("order_id")
        private String orderId;
        @JsonProperty("order_display_id")
        private Integer orderDisplayId;
        private String status;
        private PaymentInfo payment;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PaymentInfo {
        private String method;
        private BigDecimal amount;
        @JsonProperty("currency_code")
        private String currencyCode;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DeliveryResponse {
        @JsonProperty("deliveredAccount")
        private List<DeliveryItem> deliveredAccount;
        @JsonProperty("delivered_accounts")
        private List<DeliveryItem> deliveredAccounts;

        public List<DeliveryItem> resolveDeliveredItems() {
            if (deliveredAccounts != null && !deliveredAccounts.isEmpty()) {
                return deliveredAccounts;
            }
            if (deliveredAccount != null && !deliveredAccount.isEmpty()) {
                return deliveredAccount;
            }
            return List.of();
        }
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DeliveryItem {
        @JsonProperty("item_id")
        private String itemId;
        private String title;
        @JsonProperty("product_title")
        private String productTitle;
        @JsonProperty("variant_title")
        private String variantTitle;
        private BigDecimal quantity;
        @JsonProperty("display_title")
        private String displayTitle;
        private String account;
        private String password;
        @JsonProperty("additional_info")
        private String additionalInfo;
    }
}
