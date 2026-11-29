package com.botshop.common.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductAnalyticsResponse {
    private Long productId;
    private String productName;
    private String productSlug;
    private String imageUrl;
    private BigDecimal price;
    private BigDecimal costPrice;
    private Integer currentStock;
    private Long totalQuantitySold;
    private BigDecimal totalRevenue;
    private BigDecimal totalCost;
    private BigDecimal totalProfit;
    private Long totalOrders;
    private Long freeQuantity;
    private Long freeOrders;
    private BigDecimal freeCost;
    private List<DashboardAnalyticsResponse.TimelinePointDto> timeline;
}
