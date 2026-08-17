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
    private Long periodOrders;
    private Long periodPaidOrders;
    private BigDecimal growthRevenueRate;
    private BigDecimal growthOrdersRate;

    private BigDecimal totalRevenueAllTime;
    private Long totalOrdersAllTime;
    private Long totalCustomersAllTime;
    private Long availableAccounts;

    private List<TimelinePointDto> timeline;
    private List<TopProductDto> topProducts;
    private List<PaymentMethodStatDto> paymentStats;

    @Getter
    @Setter
    @Builder
    public static class TimelinePointDto {
        private String time;
        private BigDecimal revenue;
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
