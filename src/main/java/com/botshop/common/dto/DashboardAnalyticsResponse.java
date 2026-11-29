package com.botshop.common.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.List;

@Getter
@Setter
@Builder
public class DashboardAnalyticsResponse {
    private BigDecimal periodRevenue;
    private BigDecimal periodCost;
    private BigDecimal periodProfit;
    private BigDecimal periodDiscount;
    private Long periodOrders;
    private Long periodPaidOrders;
    private Long freeOrderCount;
    private Long freeItemQuantity;
    private BigDecimal freeOrderCost;
    private BigDecimal freeOrderOriginalValue;
    private BigDecimal growthRevenueRate;
    private BigDecimal growthProfitRate;
    private BigDecimal growthOrdersRate;
    private BigDecimal profitMarginRate;
    private Long ordersMissingCostCount;
    private BigDecimal averageOrderValue;
    private BigDecimal conversionRate;

    private BigDecimal totalRevenueAllTime;
    private Long totalOrdersAllTime;
    private Long totalCustomersAllTime;
    private Long availableAccounts;
    private BigDecimal totalWalletBalance;

    private Long manualPendingOrders;
    private Long attentionOrders;
    private Long lowStockProducts;
    private BigDecimal supplierBalanceVnd;
    private BigDecimal supplierLowBalanceThresholdVnd;

    private List<TimelinePointDto> timeline;
    private List<TopProductDto> topProducts;
    private List<PaymentMethodStatDto> paymentStats;

    @Getter
    @Setter
    @Builder
    public static class TimelinePointDto {
        private String time;
        private BigDecimal revenue;
        private BigDecimal cost;
        private BigDecimal profit;
        private Long orderCount;
    }

    @Getter
    @Setter
    @Builder
    public static class TopProductDto {
        private Long productId;
        private String productName;
        private Long quantity;
        private BigDecimal revenue;
        private BigDecimal cost;
        private BigDecimal profit;
    }

    @Getter
    @Setter
    @Builder
    public static class PaymentMethodStatDto {
        private String method;
        private Long orderCount;
        private BigDecimal revenue;
    }
}
