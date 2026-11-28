package com.botshop.supplier.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * DTOs matching Quang Truc Seller API v1.2.0 OpenAPI 3.0.3 specification (https://api.quangtruc.me/api/v1/openapi.json).
 */
public final class QuangTrucApiDtos {

    private QuangTrucApiDtos() {
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class MeResponse {
        private boolean success;
        @JsonProperty("chat_id")
        private Long chatId;
        private String username;
        @JsonProperty("first_name")
        private String firstName;
        private String language;
        private String currency;
        @JsonProperty("wallet_balance_usdt")
        private BigDecimal walletBalanceUsdt;
        @JsonProperty("wallet_balance_vnd")
        private BigDecimal walletBalanceVnd;
        @JsonProperty("wallet_balance_text")
        private String walletBalanceText;
        @JsonProperty("usdt_rate")
        private BigDecimal usdtRate;
        @JsonProperty("price_group")
        private String priceGroup;
        private String error;
        private String code;

        public String resolveDisplayName() {
            if (username != null && !username.isBlank()) return username.trim();
            if (firstName != null && !firstName.isBlank()) return firstName.trim();
            return "QuangTruc";
        }
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductsResponse {
        private boolean success;
        private String currency;
        private List<ServiceItem> services;
        private String error;
        private String code;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ServiceItem {
        @JsonProperty("service_id")
        private String serviceId;
        private String name;
        @JsonProperty("price_usdt")
        private BigDecimal priceUsdt;
        @JsonProperty("price_vnd")
        private BigDecimal priceVnd;
        @JsonProperty("price_text")
        private String priceText;
        private String currency;
        private String pricing;
        private Integer stock;
        @JsonProperty("in_stock")
        private Boolean inStock;
        private Boolean orderable;
        private String delivery;
        private String term;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CreateOrderResponse {
        private boolean success;
        @JsonProperty("order_id")
        private String orderId;
        private List<CreatedOrderEntry> orders;
        @JsonProperty("service_id")
        private String serviceId;
        private String service;
        private Integer quantity;
        private String currency;
        @JsonProperty("unit_price_usdt")
        private BigDecimal unitPriceUsdt;
        @JsonProperty("unit_price_vnd")
        private BigDecimal unitPriceVnd;
        @JsonProperty("total_cost_usdt")
        private BigDecimal totalCostUsdt;
        @JsonProperty("total_cost_vnd")
        private BigDecimal totalCostVnd;
        @JsonProperty("new_balance_usdt")
        private BigDecimal newBalanceUsdt;
        @JsonProperty("new_balance_vnd")
        private BigDecimal newBalanceVnd;
        private String status;
        private String delivery;
        private String message;
        @JsonProperty("idempotent_replay")
        private Boolean idempotentReplay;
        private String error;
        private String code;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CreatedOrderEntry {
        @JsonProperty("order_id")
        private String orderId;
        private String email;
        private String status;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OrderDetailResponse {
        private boolean success;
        private OrderData order;
        private String error;
        private String code;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OrderData {
        @JsonProperty("order_id")
        private String orderId;
        @JsonProperty("service_id")
        private String serviceId;
        private String service;
        private List<String> emails;
        private Integer quantity;
        private String currency;
        @JsonProperty("amount_usdt")
        private BigDecimal amountUsdt;
        @JsonProperty("amount_vnd")
        private BigDecimal amountVnd;
        @JsonProperty("amount_text")
        private String amountText;
        private String status;
        private String via;
        private String kind;
        @JsonProperty("created_at")
        private String createdAt;
        @JsonProperty("paid_at")
        private String paidAt;
        @JsonProperty("renewed_until")
        private String renewedUntil;
        private List<DeliveryEntry> deliveries;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DeliveryEntry {
        @JsonProperty("order_id")
        private String orderId;
        private String email;
        private String status;
        private Integer attempts;
        @JsonProperty("updated_at")
        private String updatedAt;
        @JsonProperty("expires_at")
        private String expiresAt;
        private Boolean active;
        @JsonProperty("current_order_id")
        private String currentOrderId;
        private String error;
        private Boolean refunded;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CustomersResponse {
        private boolean success;
        private Integer page;
        private Integer limit;
        private Integer total;
        @JsonProperty("total_pages")
        private Integer totalPages;
        private Map<String, Integer> counts;
        private Boolean partial;
        private List<CustomerSeat> customers;
        private String error;
        private String code;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CustomerSeat {
        @JsonProperty("customer_id")
        private Long customerId;
        private String email;
        @JsonProperty("order_id")
        private String orderId;
        private String status;
        @JsonProperty("expires_at")
        private String expiresAt;
        @JsonProperty("started_at")
        private String startedAt;
        @JsonProperty("remaining_seconds")
        private Long remainingSeconds;
        private Boolean renewable;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class RenewResponse {
        private boolean success;
        @JsonProperty("order_id")
        private String orderId;
        @JsonProperty("previous_order_id")
        private String previousOrderId;
        private String email;
        private Integer months;
        @JsonProperty("expires_at")
        private String expiresAt;
        private String currency;
        @JsonProperty("new_balance_usdt")
        private BigDecimal newBalanceUsdt;
        @JsonProperty("new_balance_vnd")
        private BigDecimal newBalanceVnd;
        @JsonProperty("new_balance_text")
        private String newBalanceText;
        private String error;
        private String code;
    }
}
