package com.botshop.supplier.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

public final class SupplierApiDtos {

    private SupplierApiDtos() {
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BalanceResponse {
        private boolean success;
        private String error;
        @JsonProperty("user_id")
        private Long userId;
        private String username;
        @JsonProperty("balance_vnd")
        private BigDecimal balanceVnd;
        @JsonProperty("balance_usdt")
        private BigDecimal balanceUsdt;
        @JsonProperty("usdt_vnd")
        private BigDecimal usdtVnd;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductsResponse {
        private boolean success;
        private String error;
        private List<RemoteProduct> products;
        @JsonProperty("usdt_vnd")
        private BigDecimal usdtVnd;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class RemoteProduct {
        private Long id;
        private String externalProductKey;
        private String externalVariantKey;
        private String name;
        @JsonProperty("price_vnd")
        private BigDecimal priceVnd;
        @JsonProperty("price_usdt")
        private BigDecimal priceUsdt;
        @JsonProperty("discount_threshold")
        private Integer discountThreshold;
        @JsonProperty("discount_price_vnd")
        private BigDecimal discountPriceVnd;
        @JsonProperty("discount_threshold_usdt")
        private Integer discountThresholdUsdt;
        @JsonProperty("discount_price_usdt")
        private BigDecimal discountPriceUsdt;
        private Integer stock;
        private String description;
        private String thumbnail;
        private String deliveryInstructions;
        private String resellerNotes;
        private boolean manualUpgrade;
        private String purchaseType;
        private boolean requiresCustomerEmail;
        private boolean requiresCustomerEmails;

        public String resolveRemoteKey() {
            if (externalVariantKey != null && !externalVariantKey.isBlank()) {
                return externalVariantKey.trim();
            }
            if (externalProductKey != null && !externalProductKey.isBlank()) {
                return externalProductKey.trim();
            }
            return id != null ? String.valueOf(id) : null;
        }
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BuyResponse {
        private boolean success;
        private String error;
        private BuyOrderInfo order;
        private List<String> items;
        @JsonProperty("new_balance")
        private BigDecimal newBalance;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BuyOrderInfo {
        @JsonProperty("order_group")
        private String orderGroup;
        private String product;
        private Integer quantity;
        private Integer bonus;
        @JsonProperty("total_items")
        private Integer totalItems;
        @JsonProperty("total_price")
        private BigDecimal totalPrice;
        private String currency;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BuffCheckResponse {
        private boolean success;
        private String error;
        @JsonProperty("gross_cost_vnd")
        private BigDecimal grossCostVnd;
        @JsonProperty("sell_price_vnd")
        private BigDecimal sellPriceVnd;
        @JsonProperty("sell_price_usdt")
        private BigDecimal sellPriceUsdt;
        @JsonProperty("orders_breakdown")
        private List<BuffBreakdownItem> ordersBreakdown;
        private Boolean fundable;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BuffBreakdownItem {
        @JsonProperty("line_no")
        private Integer lineNo;
        @JsonProperty("invite_code")
        private String inviteCode;
        @JsonProperty("quantity_b")
        private Integer quantityB;
        private Boolean valid;
        private String error;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BuffOrderResponse {
        private boolean success;
        private String error;
        @JsonProperty("batch_id")
        private String batchId;
        @JsonProperty("sell_price_vnd")
        private BigDecimal sellPriceVnd;
        @JsonProperty("sell_price_usdt")
        private BigDecimal sellPriceUsdt;
        private String currency;
        private List<BuffOrderLine> orders;
        @JsonProperty("status_endpoint")
        private String statusEndpoint;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BuffStatusResponse {
        private boolean success;
        private String error;
        @JsonProperty("batch_id")
        private String batchId;
        private List<BuffOrderLine> orders;
        @JsonProperty("is_done")
        private Boolean isDone;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BuffOrderLine {
        @JsonProperty("invite_code")
        private String inviteCode;
        @JsonProperty("quantity_b")
        private Integer quantityB;
        @JsonProperty("sell_price_vnd")
        private BigDecimal sellPriceVnd;
        @JsonProperty("sell_price_usdt")
        private BigDecimal sellPriceUsdt;
        private String currency;
        private String status;
        @JsonProperty("order_code")
        private String orderCode;
        @JsonProperty("completed_at")
        private String completedAt;
        private String error;
    }
}
