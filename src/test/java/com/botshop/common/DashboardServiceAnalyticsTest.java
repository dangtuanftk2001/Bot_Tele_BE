package com.botshop.common;

import com.botshop.account.repository.AccountRepository;
import com.botshop.common.dto.DashboardAnalyticsResponse;
import com.botshop.common.dto.ProductAnalyticsResponse;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.repository.projection.PaymentMethodProjection;
import com.botshop.order.repository.projection.TimelineBucketProjection;
import com.botshop.order.repository.projection.TopProductProjection;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.wallet.repository.WalletRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DashboardServiceAnalyticsTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private TelegramCustomerRepository customerRepository;
    @Mock private AccountRepository accountRepository;
    @Mock private ProductRepository productRepository;
    @Mock private WalletRepository walletRepository;
    @Mock private SupplierConfigRepository supplierConfigRepository;

    private DashboardService dashboardService;

    @BeforeEach
    void setUp() {
        dashboardService = new DashboardService(
                orderRepository,
                orderItemRepository,
                customerRepository,
                accountRepository,
                productRepository,
                walletRepository,
                supplierConfigRepository
        );
    }

    @Test
    void getDashboardAnalyticsComputesProfitMarginAovConversionAndActionCenter() {
        Instant start = Instant.parse("2026-11-20T17:00:00Z"); // 2026-11-21 00:00 VN
        Instant end = Instant.parse("2026-11-22T17:00:00Z");   // 2026-11-23 00:00 VN (2 days)
        LocalDateTime dbStart = LocalDateTime.ofInstant(start, ZoneOffset.UTC);
        LocalDateTime dbEnd = LocalDateTime.ofInstant(end, ZoneOffset.UTC);
        LocalDateTime prevDbStart = LocalDateTime.ofInstant(Instant.parse("2026-11-18T17:00:00Z"), ZoneOffset.UTC);

        when(orderRepository.sumRevenueBetween(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(new BigDecimal("1000000"));
        when(orderRepository.sumCostBetween(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(new BigDecimal("600000"));
        when(orderRepository.countCreatedOrdersBetween(eq(dbStart), eq(dbEnd))).thenReturn(10L);
        when(orderRepository.countPaidOrdersBetween(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(8L);
        when(orderRepository.countPaidOrdersMissingCostBetween(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(1L);
        when(orderRepository.sumDiscountBetween(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(new BigDecimal("50000"));
        when(orderRepository.countFreeOrdersBetween(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(2L);
        when(orderItemRepository.sumFreeQuantityBetween(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(2L);
        when(orderRepository.sumFreeOrderCostBetween(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(new BigDecimal("140000"));
        when(orderRepository.sumFreeOrderOriginalValueBetween(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(new BigDecimal("200000"));

        when(orderRepository.sumRevenueBetween(eq(prevDbStart), eq(dbStart), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(new BigDecimal("500000"));
        when(orderRepository.sumCostBetween(eq(prevDbStart), eq(dbStart), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(new BigDecimal("300000"));
        when(orderRepository.countCreatedOrdersBetween(eq(prevDbStart), eq(dbStart))).thenReturn(5L);

        when(orderRepository.sumRevenueByStatuses(DashboardService.REVENUE_STATUSES))
                .thenReturn(new BigDecimal("9000000"));
        when(orderRepository.count()).thenReturn(200L);
        when(customerRepository.count()).thenReturn(75L);
        when(accountRepository.countByStatus("AVAILABLE")).thenReturn(42L);
        when(walletRepository.sumAllBalances()).thenReturn(new BigDecimal("2500000"));

        when(orderRepository.countByStatus("PAID_MANUAL_PENDING")).thenReturn(3L);
        when(orderRepository.countByStatusIn(DashboardService.ATTENTION_STATUSES)).thenReturn(2L);
        when(productRepository.countActiveLowStockProducts(DashboardService.LOW_STOCK_THRESHOLD)).thenReturn(4L);

        SupplierConfig supplier = SupplierConfig.builder()
                .isActive(true)
                .lastBalanceVnd(new BigDecimal("150000"))
                .lowBalanceThresholdVnd(new BigDecimal("200000"))
                .build();
        when(supplierConfigRepository.findFirstByIsActiveTrueOrderByIdAsc()).thenReturn(Optional.of(supplier));

        TimelineBucketProjection day1 = mock(TimelineBucketProjection.class);
        when(day1.getBucketKey()).thenReturn("2026-11-21");
        when(day1.getRevenue()).thenReturn(new BigDecimal("400000"));
        when(day1.getCost()).thenReturn(new BigDecimal("250000"));
        when(day1.getOrderCount()).thenReturn(3L);
        when(orderRepository.aggregateDailyTimeline(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(List.of(day1));

        TopProductProjection top1 = mock(TopProductProjection.class);
        when(top1.getProductId()).thenReturn(11L);
        when(top1.getProductName()).thenReturn("ChatGPT Plus");
        when(top1.getQuantity()).thenReturn(5L);
        when(top1.getRevenue()).thenReturn(new BigDecimal("500000"));
        when(top1.getCost()).thenReturn(new BigDecimal("300000"));
        when(orderItemRepository.findTopSellingProducts(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES), any()))
                .thenReturn(List.of(top1));

        PaymentMethodProjection pm = mock(PaymentMethodProjection.class);
        when(pm.getPaymentMethod()).thenReturn("BANK_TRANSFER");
        when(pm.getOrderCount()).thenReturn(8L);
        when(pm.getRevenue()).thenReturn(new BigDecimal("1000000"));
        when(orderRepository.findPaymentMethodStatsBetween(eq(dbStart), eq(dbEnd), eq(DashboardService.REVENUE_STATUSES)))
                .thenReturn(List.of(pm));

        DashboardAnalyticsResponse res = dashboardService.getDashboardAnalytics(start, end);

        assertEquals(0, new BigDecimal("1000000").compareTo(res.getPeriodRevenue()));
        assertEquals(0, new BigDecimal("600000").compareTo(res.getPeriodCost()));
        assertEquals(0, new BigDecimal("400000").compareTo(res.getPeriodProfit()));
        assertEquals(0, new BigDecimal("50000").compareTo(res.getPeriodDiscount()));
        assertEquals(2L, res.getFreeOrderCount());
        assertEquals(2L, res.getFreeItemQuantity());
        assertEquals(0, new BigDecimal("140000").compareTo(res.getFreeOrderCost()));
        assertEquals(0, new BigDecimal("200000").compareTo(res.getFreeOrderOriginalValue()));
        assertEquals(0, new BigDecimal("40.00").compareTo(res.getProfitMarginRate()));
        assertEquals(0, new BigDecimal("100.00").compareTo(res.getGrowthRevenueRate()));
        assertEquals(0, new BigDecimal("100.00").compareTo(res.getGrowthProfitRate()));
        assertEquals(0, new BigDecimal("125000").compareTo(res.getAverageOrderValue()));
        assertEquals(0, new BigDecimal("80.00").compareTo(res.getConversionRate()));
        assertEquals(1L, res.getOrdersMissingCostCount());
        assertEquals(0, new BigDecimal("2500000").compareTo(res.getTotalWalletBalance()));
        assertEquals(3L, res.getManualPendingOrders());
        assertEquals(2L, res.getAttentionOrders());
        assertEquals(4L, res.getLowStockProducts());
        assertEquals(0, new BigDecimal("150000").compareTo(res.getSupplierBalanceVnd()));
        assertEquals(0, new BigDecimal("200000").compareTo(res.getSupplierLowBalanceThresholdVnd()));

        assertEquals(2, res.getTimeline().size());
        assertEquals("21/11", res.getTimeline().get(0).getTime());
        assertEquals(0, new BigDecimal("250000").compareTo(res.getTimeline().get(0).getCost()));
        assertEquals(0, new BigDecimal("150000").compareTo(res.getTimeline().get(0).getProfit()));

        assertEquals(1, res.getTopProducts().size());
        assertEquals(0, new BigDecimal("200000").compareTo(res.getTopProducts().get(0).getProfit()));
    }

    @Test
    void getDashboardAnalyticsHandlesZeroRevenueAndNegativePreviousProfitGracefully() {
        Instant start = Instant.parse("2026-11-21T17:00:00Z");
        Instant end = Instant.parse("2026-11-22T17:00:00Z");
        LocalDateTime dbStart = LocalDateTime.ofInstant(start, ZoneOffset.UTC);
        LocalDateTime dbEnd = LocalDateTime.ofInstant(end, ZoneOffset.UTC);
        LocalDateTime prevDbStart = LocalDateTime.ofInstant(Instant.parse("2026-11-20T17:00:00Z"), ZoneOffset.UTC);

        when(orderRepository.sumRevenueBetween(eq(dbStart), eq(dbEnd), any())).thenReturn(BigDecimal.ZERO);
        when(orderRepository.sumCostBetween(eq(dbStart), eq(dbEnd), any())).thenReturn(BigDecimal.ZERO);
        when(orderRepository.countCreatedOrdersBetween(eq(dbStart), eq(dbEnd))).thenReturn(0L);
        when(orderRepository.countPaidOrdersBetween(eq(dbStart), eq(dbEnd), any())).thenReturn(0L);
        when(orderRepository.countPaidOrdersMissingCostBetween(eq(dbStart), eq(dbEnd), any())).thenReturn(0L);

        when(orderRepository.sumRevenueBetween(eq(prevDbStart), eq(dbStart), any())).thenReturn(new BigDecimal("10000"));
        when(orderRepository.sumCostBetween(eq(prevDbStart), eq(dbStart), any())).thenReturn(new BigDecimal("20000"));
        when(orderRepository.countCreatedOrdersBetween(eq(prevDbStart), eq(dbStart))).thenReturn(0L);

        when(orderRepository.sumRevenueByStatuses(any())).thenReturn(BigDecimal.ZERO);
        when(walletRepository.sumAllBalances()).thenReturn(BigDecimal.ZERO);
        when(supplierConfigRepository.findFirstByIsActiveTrueOrderByIdAsc()).thenReturn(Optional.empty());
        when(orderRepository.aggregateHourlyTimeline(any(), any(), any())).thenReturn(List.of());
        when(orderItemRepository.findTopSellingProducts(any(), any(), any(), any())).thenReturn(List.of());
        when(orderRepository.findPaymentMethodStatsBetween(any(), any(), any())).thenReturn(List.of());

        DashboardAnalyticsResponse res = dashboardService.getDashboardAnalytics(start, end);

        assertEquals(0, BigDecimal.ZERO.compareTo(res.getProfitMarginRate()));
        assertEquals(0, BigDecimal.ZERO.compareTo(res.getAverageOrderValue()));
        assertEquals(0, BigDecimal.ZERO.compareTo(res.getConversionRate()));
        assertNull(res.getGrowthProfitRate());
        assertNull(res.getSupplierBalanceVnd());
    }

    @Test
    void getProductAnalyticsReturnsLiveStockCostAndProfit() {
        Instant start = Instant.parse("2026-11-21T17:00:00Z");
        Instant end = Instant.parse("2026-11-22T17:00:00Z");
        Product product = Product.builder()
                .id(7L)
                .name("Claude Pro")
                .slug("claude-pro")
                .deliveryMode("AUTO")
                .price(new BigDecimal("150000"))
                .costPrice(new BigDecimal("90000"))
                .stockCount(1)
                .build();

        when(productRepository.findById(7L)).thenReturn(Optional.of(product));
        when(accountRepository.countByProductIdAndStatus(7L, "AVAILABLE")).thenReturn(12L);
        when(orderItemRepository.sumQuantitySoldByProductBetween(eq(7L), any(), any(), any())).thenReturn(4L);
        when(orderItemRepository.sumRevenueByProductBetween(eq(7L), any(), any(), any())).thenReturn(new BigDecimal("600000"));
        when(orderItemRepository.sumCostByProductBetween(eq(7L), any(), any(), any())).thenReturn(new BigDecimal("360000"));
        when(orderItemRepository.countOrdersByProductBetween(eq(7L), any(), any(), any())).thenReturn(3L);
        when(orderItemRepository.sumFreeQuantityByProductBetween(eq(7L), any(), any(), any())).thenReturn(2L);
        when(orderItemRepository.countFreeOrdersByProductBetween(eq(7L), any(), any(), any())).thenReturn(1L);
        when(orderItemRepository.sumFreeCostByProductBetween(eq(7L), any(), any(), any())).thenReturn(new BigDecimal("180000"));
        when(orderItemRepository.aggregateHourlyTimelineByProduct(eq(7L), any(), any(), any())).thenReturn(List.of());

        ProductAnalyticsResponse res = dashboardService.getProductAnalytics(7L, start, end);

        assertEquals(12, res.getCurrentStock());
        assertEquals(0, new BigDecimal("90000").compareTo(res.getCostPrice()));
        assertEquals(0, new BigDecimal("360000").compareTo(res.getTotalCost()));
        assertEquals(0, new BigDecimal("240000").compareTo(res.getTotalProfit()));
        assertEquals(2L, res.getFreeQuantity());
        assertEquals(1L, res.getFreeOrders());
        assertEquals(0, new BigDecimal("180000").compareTo(res.getFreeCost()));
    }
}
