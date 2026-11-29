package com.botshop.bot.handlers;

import com.botshop.account.repository.AccountRepository;
import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.common.DashboardService;
import com.botshop.common.dto.DashboardAnalyticsResponse;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.repository.projection.TopProductProjection;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.entity.SupplierRemoteStockSnapshot;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.supplier.repository.SupplierRemoteStockSnapshotRepository;
import com.botshop.supplier.service.SupplierSyncService;
import com.botshop.wallet.repository.WalletRepository;
import com.botshop.wallet.repository.WalletTransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdminGroupCommandHandlerTest {

    private static final LocalDate FIXED_TODAY = LocalDate.of(2026, 11, 28);

    private BotConfig botConfig;
    private BotMessageSender messageSender;
    private DashboardService dashboardService;
    private OrderRepository orderRepository;
    private OrderItemRepository orderItemRepository;
    private ProductRepository productRepository;
    private AccountRepository accountRepository;
    private WalletRepository walletRepository;
    private WalletTransactionRepository walletTransactionRepository;
    private PaymentWebhookEventRepository paymentWebhookEventRepository;
    private SupplierConfigRepository supplierConfigRepository;
    private SupplierRemoteStockSnapshotRepository snapshotRepository;
    private DeliveryOutboxRepository deliveryOutboxRepository;
    private SupplierSyncService supplierSyncService;

    private AdminGroupCommandHandler handler;

    @BeforeEach
    void setUp() {
        botConfig = mock(BotConfig.class);
        messageSender = mock(BotMessageSender.class);
        dashboardService = mock(DashboardService.class);
        orderRepository = mock(OrderRepository.class);
        orderItemRepository = mock(OrderItemRepository.class);
        productRepository = mock(ProductRepository.class);
        accountRepository = mock(AccountRepository.class);
        walletRepository = mock(WalletRepository.class);
        walletTransactionRepository = mock(WalletTransactionRepository.class);
        paymentWebhookEventRepository = mock(PaymentWebhookEventRepository.class);
        supplierConfigRepository = mock(SupplierConfigRepository.class);
        snapshotRepository = mock(SupplierRemoteStockSnapshotRepository.class);
        deliveryOutboxRepository = mock(DeliveryOutboxRepository.class);
        supplierSyncService = mock(SupplierSyncService.class);

        handler = new AdminGroupCommandHandler(
                botConfig,
                messageSender,
                dashboardService,
                orderRepository,
                orderItemRepository,
                productRepository,
                accountRepository,
                walletRepository,
                walletTransactionRepository,
                paymentWebhookEventRepository,
                supplierConfigRepository,
                snapshotRepository,
                deliveryOutboxRepository,
                supplierSyncService
        );

        DashboardAnalyticsResponse mockAnalytics = DashboardAnalyticsResponse.builder()
                .periodRevenue(new BigDecimal("2500000"))
                .periodCost(new BigDecimal("1700000"))
                .periodProfit(new BigDecimal("800000"))
                .profitMarginRate(new BigDecimal("32.0"))
                .growthRevenueRate(new BigDecimal("15.5"))
                .periodOrders(20L)
                .periodPaidOrders(18L)
                .averageOrderValue(new BigDecimal("138889"))
                .totalWalletBalance(new BigDecimal("4200000"))
                .paymentStats(List.of(
                        DashboardAnalyticsResponse.PaymentMethodStatDto.builder()
                                .method("BANK_TRANSFER").orderCount(10L).revenue(new BigDecimal("1500000")).build(),
                        DashboardAnalyticsResponse.PaymentMethodStatDto.builder()
                                .method("WALLET").orderCount(8L).revenue(new BigDecimal("1000000")).build()
                ))
                .build();
        when(dashboardService.getDashboardAnalytics(any(), any())).thenReturn(mockAnalytics);
        when(walletRepository.sumAllBalances()).thenReturn(new BigDecimal("4200000"));
        when(walletTransactionRepository.summarizeByTypeBetween(any(), any())).thenReturn(List.of(
                new Object[]{"DEPOSIT", 5L, new BigDecimal("1200000")},
                new Object[]{"PURCHASE", 8L, new BigDecimal("1000000")}
        ));
    }

    @Test
    void revenueCommandsAndNaturalVietnamese_parsePeriodsAndRenderCompactReport() {
        TopProductProjection top1 = topProduct(1L, "ChatGPT Plus 1M", 10L, "1500000", "1000000");
        when(orderItemRepository.findProductRevenueBreakdown(any(), any(), any(), any()))
                .thenReturn(List.of(top1));
        when(orderRepository.sumDiscountBetween(any(), any(), any())).thenReturn(new BigDecimal("150000"));
        when(orderRepository.countFreeOrdersBetween(any(), any(), any())).thenReturn(2L);
        when(orderItemRepository.sumFreeQuantityBetween(any(), any(), any())).thenReturn(3L);
        when(orderRepository.sumFreeOrderCostBetween(any(), any(), any())).thenReturn(new BigDecimal("140000"));
        when(orderRepository.sumFreeOrderOriginalValueBetween(any(), any(), any())).thenReturn(new BigDecimal("200000"));

        AdminGroupCommandHandler.RenderedReply todayReply =
                handler.resolveMessageReply("/dt", FIXED_TODAY, true);
        assertNotNull(todayReply);
        assertTrue(todayReply.text().contains("HÔM NAY (28/11/2026)"));
        assertTrue(todayReply.text().contains("2,500,000đ"));
        assertTrue(todayReply.text().contains("Giảm giá đơn bán (Voucher/Sale):* -150,000đ"));
        assertTrue(todayReply.text().contains("+800,000đ"));
        assertTrue(todayReply.text().contains("Đơn miễn phí 0đ (tách riêng):* *2* đơn (*3* sp)"));
        assertTrue(todayReply.text().contains("Vốn xuất: 140,000đ"));
        assertTrue(todayReply.text().contains("ChatGPT Plus 1M"));
        assertNotNull(todayReply.keyboard());

        AdminGroupCommandHandler.RenderedReply yesterdayNatural =
                handler.resolveMessageReply("doanh thu hôm qua", FIXED_TODAY, true);
        assertNotNull(yesterdayNatural);
        assertTrue(yesterdayNatural.text().contains("HÔM QUA (27/11/2026)"));

        AdminGroupCommandHandler.RenderedReply explicitDate =
                handler.resolveMessageReply("/dt 20/11", FIXED_TODAY, true);
        assertNotNull(explicitDate);
        assertTrue(explicitDate.text().contains("NGÀY 20/11/2026"));

        AdminGroupCommandHandler.RenderedReply naturalQuestion =
                handler.resolveMessageReply("hôm nay bán được bao nhiêu?", FIXED_TODAY, true);
        assertNotNull(naturalQuestion);
        assertTrue(naturalQuestion.text().contains("HÔM NAY (28/11/2026)"));
    }

    @Test
    void productRevenueCommandsAndKeywordSearch_workInSlashAndNaturalText() {
        TopProductProjection top1 = topProduct(1L, "ChatGPT Plus 1M", 10L, "1500000", "1000000");
        TopProductProjection top2 = topProduct(2L, "Netflix 4K 1M", 5L, "500000", "300000");
        when(orderItemRepository.findProductRevenueBreakdown(any(), any(), any(), any()))
                .thenReturn(List.of(top1, top2));

        AdminGroupCommandHandler.RenderedReply allProducts =
                handler.resolveMessageReply("doanh thu từng sản phẩm tháng này", FIXED_TODAY, true);
        assertNotNull(allProducts);
        assertTrue(allProducts.text().contains("DOANH THU TỪNG SẢN PHẨM — THÁNG 11/2026"));
        assertTrue(allProducts.text().contains("ChatGPT Plus 1M"));
        assertTrue(allProducts.text().contains("Netflix 4K 1M"));

        Product chatgpt = Product.builder()
                .id(10L).name("ChatGPT Plus 1M").slug("chatgpt-plus").deliveryMode("MANUAL").stockCount(7).build();
        when(productRepository.findAll()).thenReturn(List.of(chatgpt));
        when(orderItemRepository.sumQuantitySoldByProductBetween(eq(10L), any(), any(), any())).thenReturn(12L);
        when(orderItemRepository.sumRevenueByProductBetween(eq(10L), any(), any(), any())).thenReturn(new BigDecimal("1800000"));
        when(orderItemRepository.sumCostByProductBetween(eq(10L), any(), any(), any())).thenReturn(new BigDecimal("1200000"));
        when(orderItemRepository.countOrdersByProductBetween(eq(10L), any(), any(), any())).thenReturn(9L);

        AdminGroupCommandHandler.RenderedReply byKeywordSlash =
                handler.resolveMessageReply("/sp chatgpt 7ngay", FIXED_TODAY, true);
        assertNotNull(byKeywordSlash);
        assertTrue(byKeywordSlash.text().contains("ChatGPT Plus 1M"));
        assertTrue(byKeywordSlash.text().contains("7 NGÀY"));
        assertTrue(byKeywordSlash.text().contains("1,800,000đ"));
        assertTrue(byKeywordSlash.text().contains("+600,000đ"));

        AdminGroupCommandHandler.RenderedReply byKeywordNatural =
                handler.resolveMessageReply("doanh thu chatgpt hôm qua", FIXED_TODAY, true);
        assertNotNull(byKeywordNatural);
        assertTrue(byKeywordNatural.text().contains("ChatGPT Plus 1M"));
        assertTrue(byKeywordNatural.text().contains("HÔM QUA"));
    }

    @Test
    void group1Queue_group2Suppliers_andCasualGroupChatStaysSilent() {
        when(orderRepository.countByStatus("PAID_MANUAL_PENDING")).thenReturn(2L);
        when(orderRepository.countByStatusIn(any())).thenReturn(1L);
        when(paymentWebhookEventRepository.countByStatusIn(any())).thenReturn(1L);
        when(orderRepository.findTop15ByStatusInOrderByCreatedAtDesc(any())).thenReturn(List.of(
                OrderTable.builder().orderCode("ORD_M1").status("PAID_MANUAL_PENDING").totalAmount(new BigDecimal("120000")).build()
        ));
        when(paymentWebhookEventRepository.findTop5ByStatusInOrderByCreatedAtDesc(any())).thenReturn(List.of(
                PaymentWebhookEvent.builder().providerTransactionId("FT123").amount(new BigDecimal("99000")).status("REVIEW_REQUIRED").errorCode("NO_PAYMENT_CODE").build()
        ));

        AdminGroupCommandHandler.RenderedReply queueReply =
                handler.resolveMessageReply("/donloi", FIXED_TODAY, true);
        assertNotNull(queueReply);
        assertTrue(queueReply.text().contains("ORD_M1"));
        assertTrue(queueReply.text().contains("FT123"));

        SupplierConfig sup = SupplierConfig.builder()
                .id(1L).name("TunVnMMO").providerType("TUNVNMMO").isActive(true)
                .lastBalanceVnd(new BigDecimal("950000")).build();
        when(supplierConfigRepository.findAllByOrderByIdAsc()).thenReturn(List.of(sup));
        when(snapshotRepository.findBySupplierId(1L)).thenReturn(List.of(
                SupplierRemoteStockSnapshot.builder().supplierId(1L).remoteKey("10").productName("Claude Pro").lastStock(5).lastPriceVnd(new BigDecimal("110000")).build()
        ));
        when(snapshotRepository.findAll()).thenReturn(List.of(
                SupplierRemoteStockSnapshot.builder().supplierId(1L).remoteKey("10").productName("Claude Pro").lastStock(5).lastPriceVnd(new BigDecimal("110000")).build()
        ));
        when(productRepository.findByDeliveryModeIgnoreCase("EXTERNAL_API")).thenReturn(List.of());

        AdminGroupCommandHandler.RenderedReply supReply = handler.resolveMessageReply("/nguon", FIXED_TODAY, true);
        assertNotNull(supReply);
        assertTrue(supReply.text().contains("TunVnMMO"));
        assertTrue(supReply.text().contains("950,000đ"));

        AdminGroupCommandHandler.RenderedReply catalogSearch = handler.resolveMessageReply("/hangmoi claude", FIXED_TODAY, true);
        assertNotNull(catalogSearch);
        assertTrue(catalogSearch.text().contains("Claude Pro"));
        assertTrue(catalogSearch.text().contains("Chưa bán"));

        // Tin nhắn trao đổi bình thường trong Group -> bot im lặng (không spam)
        assertNull(handler.resolveMessageReply("ok em xử lý xong đơn này rồi nhé", FIXED_TODAY, true));
        assertNull(handler.resolveMessageReply("cảm ơn nhé", FIXED_TODAY, true));
    }

    @Test
    void dailySummary_sendsEndOfDayReportToGroup3() {
        when(botConfig.getWalletGroupChatId()).thenReturn(-1003333L);
        when(orderItemRepository.findProductRevenueBreakdown(any(), any(), any(), any())).thenReturn(List.of());

        handler.sendDailySummaryToWalletGroup();

        verify(messageSender, times(1)).sendMessageToUser(eq(-1003333L), contains("TỔNG KẾT DOANH THU CUỐI NGÀY"));
    }

    @Test
    void group1OrderDetailLookup_showsErrorAndOutboxWithoutLeakingCredentials() {
        Product p = Product.builder().id(1L).name("ChatGPT Plus 1M").build();
        OrderTable ord = OrderTable.builder()
                .id(55L)
                .orderCode("ORD_1A2B3C4D")
                .status("DELIVERY_FAILED")
                .deliveryMode("AUTO")
                .orderType("STANDARD")
                .paymentMethod("BANK_TRANSFER")
                .customerUsername("khach_vip")
                .customerTelegramId(888L)
                .totalAmount(new BigDecimal("180000"))
                .costTotal(new BigDecimal("120000"))
                .adminNote("Khách báo chặn bot")
                .createdAt(LocalDateTime.of(2026, 11, 28, 10, 0))
                .build();
        OrderItem item = OrderItem.builder().id(1L).order(ord).product(p).quantity(1).subtotal(new BigDecimal("180000")).build();
        DeliveryOutbox outbox = DeliveryOutbox.builder()
                .orderId(55L)
                .status("FAILED")
                .retryCount(3)
                .deliveryUncertain(true)
                .lastError("Forbidden: bot was blocked by the user")
                .credentialContent("SECRET_USER|SECRET_PASSWORD_999")
                .build();

        when(orderRepository.findByOrderCode("ORD_1A2B3C4D")).thenReturn(Optional.of(ord));
        when(orderItemRepository.findByOrderIdOrderByIdAsc(55L)).thenReturn(List.of(item));
        when(deliveryOutboxRepository.findByOrderId(55L)).thenReturn(Optional.of(outbox));

        AdminGroupCommandHandler.RenderedReply slashReply =
                handler.resolveMessageReply("/don ORD_1A2B3C4D", FIXED_TODAY, true, -1001L);
        assertNotNull(slashReply);
        assertTrue(slashReply.text().contains("ORD_1A2B3C4D"));
        assertTrue(slashReply.text().contains("ChatGPT Plus 1M"));
        assertTrue(slashReply.text().contains("bot was blocked"));
        assertTrue(slashReply.text().contains("CÓ THỂ đã nhận hàng"));
        assertFalse(slashReply.text().contains("SECRET_PASSWORD_999"));

        // Nhập tự nhiên hoặc dán trực tiếp mã đơn cũng tra được
        AdminGroupCommandHandler.RenderedReply bareCodeReply =
                handler.resolveMessageReply("xem đơn ORD-1A2B3C4D", FIXED_TODAY, true, -1001L);
        assertNotNull(bareCodeReply);
        assertTrue(bareCodeReply.text().contains("ORD_1A2B3C4D"));

        // Đơn miễn phí 0đ (voucher 100%) hiện tách riêng khỏi lãi KD, không báo lỗ âm
        OrderTable freeOrd = OrderTable.builder()
                .id(56L)
                .orderCode("ORD_FREE100")
                .status("COMPLETED")
                .deliveryMode("AUTO")
                .orderType("STANDARD")
                .paymentMethod("FREE_VOUCHER")
                .voucherCode("TANG100")
                .subtotalAmount(new BigDecimal("100000"))
                .discountAmount(new BigDecimal("100000"))
                .totalAmount(BigDecimal.ZERO)
                .costTotal(new BigDecimal("70000"))
                .createdAt(LocalDateTime.of(2026, 11, 28, 11, 0))
                .build();
        when(orderRepository.findByOrderCode("ORD_FREE100")).thenReturn(Optional.of(freeOrd));
        when(orderItemRepository.findByOrderIdOrderByIdAsc(56L)).thenReturn(List.of());
        when(deliveryOutboxRepository.findByOrderId(56L)).thenReturn(Optional.empty());

        AdminGroupCommandHandler.RenderedReply freeReply =
                handler.resolveMessageReply("/don ORD_FREE100", FIXED_TODAY, true, -1001L);
        assertNotNull(freeReply);
        assertTrue(freeReply.text().contains("Đơn miễn phí — tách riêng khỏi lãi KD"));
        assertTrue(freeReply.text().contains("Vốn xuất: 70,000đ"));
        assertFalse(freeReply.text().contains("Lãi: -70,000đ"));
    }

    @Test
    void group2ManualSyncAndContextAwareHelp_tailorOutputPerGroup() {
        assertTrue(AdminGroupCommandHandler.isManualSyncTrigger("/quetkho"));
        assertTrue(AdminGroupCommandHandler.isManualSyncTrigger("/quetkho@test_bot"));
        assertTrue(AdminGroupCommandHandler.isManualSyncTrigger("quét kho"));
        assertTrue(AdminGroupCommandHandler.isManualSyncTrigger("đồng bộ nguồn"));
        assertFalse(AdminGroupCommandHandler.isManualSyncTrigger("xin chào"));

        SupplierConfig tun = SupplierConfig.builder()
                .id(1L).name("TunVnMMO").providerType("TUNVNMMO").isActive(true).apiKeyEncrypted("enc1").build();
        SupplierConfig robo = SupplierConfig.builder()
                .id(2L).name("Roboticvn").providerType("ROBOTICVN").isActive(true).apiKeyEncrypted("enc2").build();
        when(supplierConfigRepository.findByIsActiveTrue()).thenReturn(List.of(tun, robo));
        when(supplierSyncService.syncSupplier(1L)).thenReturn(new SupplierSyncService.SyncSummary(12, 2, new BigDecimal("500000"), null));
        when(supplierSyncService.syncSupplier(2L)).thenReturn(new SupplierSyncService.SyncSummary(5, 0, new BigDecimal("300000"), null));

        AdminGroupCommandHandler.RenderedReply syncReport = handler.executeSyncNowReport();
        assertTrue(syncReport.text().contains("HOÀN TẤT ĐỒNG BỘ NGUỒN API"));
        assertTrue(syncReport.text().contains("TunVnMMO"));
        assertTrue(syncReport.text().contains("Roboticvn"));
        verify(supplierSyncService).scanRoboticvnFullCatalogForStockAlerts(2L);

        // /lenh thông minh theo từng Group
        when(botConfig.getOrderActionGroupChatId()).thenReturn(-100111L);
        when(botConfig.getSupplierStockGroupChatId()).thenReturn(-100222L);
        when(botConfig.getWalletGroupChatId()).thenReturn(-100333L);

        assertTrue(handler.resolveMessageReply("/lenh", FIXED_TODAY, true, -100111L).text().contains("TRỢ LÝ GROUP 1"));
        assertTrue(handler.resolveMessageReply("/lenh", FIXED_TODAY, true, -100222L).text().contains("TRỢ LÝ GROUP 2"));
        assertTrue(handler.resolveMessageReply("/lenh", FIXED_TODAY, true, -100333L).text().contains("TRỢ LÝ GROUP 3"));
        assertTrue(handler.resolveMessageReply("/lenh", FIXED_TODAY, false, 99999L).text().contains("TRỢ LÝ QUẢN TRỊ BOTSHOP"));
    }

    private static TopProductProjection topProduct(long id, String name, long qty, String rev, String cost) {
        return new TopProductProjection() {
            @Override public Long getProductId() { return id; }
            @Override public String getProductName() { return name; }
            @Override public Long getQuantity() { return qty; }
            @Override public BigDecimal getRevenue() { return new BigDecimal(rev); }
            @Override public BigDecimal getCost() { return new BigDecimal(cost); }
        };
    }
}
