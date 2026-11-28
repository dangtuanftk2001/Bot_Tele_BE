package com.botshop.bot;

import com.botshop.bot.model.ActiveBotConfigSnapshot;
import com.botshop.bot.model.BotMode;
import com.botshop.bot.repository.BotConfigRepository;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.AdminOrderTelegramNotifier;
import com.botshop.order.service.RenewalReminderService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.entity.SupplierRemoteStockSnapshot;
import com.botshop.supplier.entity.SupplierSeat;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.supplier.repository.SupplierRemoteStockSnapshotRepository;
import com.botshop.supplier.repository.SupplierSeatRepository;
import com.botshop.supplier.service.SupplierCatalogStockAlertService;
import com.botshop.user.UserRepository;
import com.botshop.wallet.entity.Wallet;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.service.WalletTelegramNotifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdminNotificationGroupsTest {

    private static final long ADMIN_DM_ID = 111111L;
    private static final long GROUP_1_ORDER_ACTION = -1001111111111L;
    private static final long GROUP_2_SUPPLIER_STOCK = -1002222222222L;
    private static final long GROUP_3_WALLET = -1003333333333L;
    private static final long GROUP_4_RENEWAL = -1004444444444L;

    private BotConfig botConfig;
    private BotMessageSender messageSender;

    @BeforeEach
    void setUp() {
        UserRepository userRepo = mock(UserRepository.class);
        BotConfigRepository botConfigRepo = mock(BotConfigRepository.class);
        botConfig = new BotConfig(userRepo, botConfigRepo);
        botConfig.updateSnapshot(new ActiveBotConfigSnapshot(
                "test_bot", BotMode.WEBHOOK, null, ADMIN_DM_ID, "@admin", null, null, null, null,
                GROUP_1_ORDER_ACTION, GROUP_2_SUPPLIER_STOCK, GROUP_3_WALLET, GROUP_4_RENEWAL
        ));
        messageSender = mock(BotMessageSender.class);
    }

    @Test
    void group1_manualPaidAndOrderIssue_routeToOrderActionGroup_andFallbackToAdminDm() {
        OrderItemRepository itemRepo = mock(OrderItemRepository.class);
        SupplierConfigRepository supRepo = mock(SupplierConfigRepository.class);
        AdminOrderTelegramNotifier notifier = new AdminOrderTelegramNotifier(botConfig, messageSender, itemRepo, supRepo);

        OrderTable order = OrderTable.builder()
                .id(10L)
                .orderCode("ORD-MANUAL-1")
                .customerUsername("khach1")
                .customerTelegramId(999L)
                .totalAmount(new BigDecimal("150000"))
                .deliveryMode("MANUAL")
                .paymentMethod("BANK_TRANSFER")
                .build();

        Product prod = Product.builder().id(1L).name("ChatGPT Plus 1M").build();
        OrderItem item = OrderItem.builder().id(1L).product(prod).quantity(1).build();

        notifier.notifyManualOrderPaidAfterCommit(order, List.of(item));
        notifier.notifyOrderIssueAfterCommit(order, "LỖI GIAO HÀNG", "Hết kho nguồn");

        ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
        verify(messageSender, times(2)).sendMessageToUser(eq(GROUP_1_ORDER_ACTION), msgCaptor.capture());
        assertTrue(msgCaptor.getAllValues().get(0).contains("ĐƠN THỦ CÔNG MỚI CẦN GIAO"));
        assertTrue(msgCaptor.getAllValues().get(1).contains("LỖI GIAO HÀNG"));

        // Khi chưa cấu hình Group 1 -> fallback về Admin DM
        botConfig.updateSnapshot(new ActiveBotConfigSnapshot(
                "test_bot", BotMode.WEBHOOK, null, ADMIN_DM_ID, "@admin", null, null, null, null,
                null, null, null, null
        ));
        notifier.notifyOrderIssueAfterCommit(order, "CẢNH BÁO FALLBACK", "Test fallback");
        verify(messageSender).sendMessageToUser(eq(ADMIN_DM_ID), contains("CẢNH BÁO FALLBACK"));
    }

    @Test
    void group2_supplierCatalogStockAlert_silentBaselineThenAlertsUnsoldAndRestockedProducts() {
        SupplierRemoteStockSnapshotRepository snapRepo = mock(SupplierRemoteStockSnapshotRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        SupplierCatalogStockAlertService service =
                new SupplierCatalogStockAlertService(snapRepo, productRepo, botConfig, messageSender);

        SupplierConfig supplier = SupplierConfig.builder()
                .id(5L)
                .name("TunVnMMO")
                .providerType("TUNVNMMO")
                .build();

        // Sản phẩm ID=101 đã bán trên shop; ID=202 chưa bán trên shop
        Product soldLocal = Product.builder()
                .id(1L)
                .supplierId(5L)
                .deliveryMode("EXTERNAL_API")
                .externalProductId(101L)
                .externalProductKey("101")
                .build();
        when(productRepo.findBySupplierId(5L)).thenReturn(List.of(soldLocal));

        // Lần 1: DB chưa có snapshot -> khởi tạo baseline âm thầm, KHÔNG spam group
        when(snapRepo.findBySupplierId(5L)).thenReturn(List.of());
        Map<String, SupplierApiDtos.RemoteProduct> firstBatch = new LinkedHashMap<>();
        firstBatch.put("101", remoteProduct(101L, "ChatGPT Plus 1M", 0, 50000));
        service.evaluateAndNotify(supplier, firstBatch);
        verify(snapRepo).saveAll(anyList());
        verify(messageSender, never()).sendMessageToUser(anyLong(), anyString());

        // Lần 2: ID=101 có hàng lại (0 -> 15), ID=202 là SP mới chưa bán trên shop (stock=8)
        SupplierRemoteStockSnapshot existing101 = SupplierRemoteStockSnapshot.builder()
                .id(1L)
                .supplierId(5L)
                .remoteKey("101")
                .productName("ChatGPT Plus 1M")
                .lastStock(0)
                .lastPriceVnd(new BigDecimal("50000"))
                .build();
        when(snapRepo.findBySupplierId(5L)).thenReturn(List.of(existing101));

        Map<String, SupplierApiDtos.RemoteProduct> secondBatch = new LinkedHashMap<>();
        secondBatch.put("101", remoteProduct(101L, "ChatGPT Plus 1M", 15, 50000));
        secondBatch.put("202", remoteProduct(202L, "Claude Pro New", 8, 120000));

        service.evaluateAndNotify(supplier, secondBatch);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(messageSender, timeout(2000).times(1)).sendMessageToUser(eq(GROUP_2_SUPPLIER_STOCK), captor.capture());
        String sent = captor.getValue();
        assertTrue(sent.contains("NGUỒN API CÓ HÀNG MỚI"));
        assertTrue(sent.contains("ChatGPT Plus 1M"));
        assertTrue(sent.contains("Đang bán"));
        assertTrue(sent.contains("Claude Pro New"));
        assertTrue(sent.contains("Chưa bán"));
    }

    @Test
    void group1AndGroup3_paymentReviewAndBankOrderPayment_routeProperly() {
        OrderItemRepository itemRepo = mock(OrderItemRepository.class);
        SupplierConfigRepository supRepo = mock(SupplierConfigRepository.class);
        AdminOrderTelegramNotifier orderNotifier = new AdminOrderTelegramNotifier(botConfig, messageSender, itemRepo, supRepo);

        orderNotifier.notifyPaymentReviewAfterCommit(
                new BigDecimal("180000"),
                "FT26112899",
                "CHUYEN KHOAN KHONG CO MA",
                "không tìm thấy mã đơn/mã nạp trong nội dung chuyển khoản",
                "Vào tab Đối soát thanh toán để xử lý."
        );

        ArgumentCaptor<String> g1Captor = ArgumentCaptor.forClass(String.class);
        verify(messageSender).sendMessageToUser(eq(GROUP_1_ORDER_ACTION), g1Captor.capture());
        assertTrue(g1Captor.getValue().contains("GIAO DỊCH NGÂN HÀNG CẦN ĐỐI SOÁT"));
        assertTrue(g1Captor.getValue().contains("180,000đ"));

        WalletTelegramNotifier walletNotifier = new WalletTelegramNotifier(botConfig, messageSender);
        OrderTable bankOrder = OrderTable.builder()
                .orderCode("ORD_BANK99")
                .customerUsername("minh_kh")
                .customerTelegramId(444L)
                .totalAmount(new BigDecimal("350000"))
                .build();
        walletNotifier.notifyBankOrderPaymentAfterCommit(bankOrder, new BigDecimal("350000"), "FT998877", false);

        ArgumentCaptor<String> g3Captor = ArgumentCaptor.forClass(String.class);
        verify(messageSender, timeout(2000)).sendMessageToUser(eq(GROUP_3_WALLET), g3Captor.capture());
        assertTrue(g3Captor.getValue().contains("NHẬN CHUYỂN KHOẢN ĐƠN HÀNG"));
        assertTrue(g3Captor.getValue().contains("+350,000đ"));
        assertTrue(g3Captor.getValue().contains("ORD_BANK99"));
    }

    @Test
    void group3_walletNotifier_formatsDepositAndPurchaseAndSendsToWalletGroup() {
        WalletTelegramNotifier notifier = new WalletTelegramNotifier(botConfig, messageSender);

        TelegramCustomer customer = TelegramCustomer.builder()
                .telegramId(777888L)
                .username("alice_vn")
                .firstName("Alice")
                .build();
        Wallet wallet = Wallet.builder().id(1L).customer(customer).balance(new BigDecimal("200000")).build();

        WalletTransaction deposit = WalletTransaction.builder()
                .wallet(wallet)
                .type("DEPOSIT")
                .amount(new BigDecimal("200000"))
                .balanceBefore(BigDecimal.ZERO)
                .balanceAfter(new BigDecimal("200000"))
                .referenceCode("NAP12345")
                .description("Nạp tiền tự động SePay")
                .build();

        WalletTransaction purchase = WalletTransaction.builder()
                .wallet(wallet)
                .type("PURCHASE")
                .amount(new BigDecimal("-50000"))
                .balanceBefore(new BigDecimal("200000"))
                .balanceAfter(new BigDecimal("150000"))
                .referenceCode("ORD-99")
                .description("Thanh toán đơn ORD-99")
                .build();

        notifier.notifyTransactionAfterCommit(deposit);
        notifier.notifyTransactionAfterCommit(purchase);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(messageSender, timeout(2000).times(2)).sendMessageToUser(eq(GROUP_3_WALLET), captor.capture());
        List<String> msgs = captor.getAllValues();
        assertTrue(msgs.stream().anyMatch(m -> m.contains("NẠP TIỀN VÀO VÍ") && m.contains("+200,000đ")));
        assertTrue(msgs.stream().anyMatch(m -> m.contains("TRỪ TIỀN TỪ VÍ") && m.contains("-50,000đ")));
    }

    @Test
    void group4_durationParsing_andSeatAndOrderExpiryAlertsWithoutDuplicates() {
        // Kiểm tra nhận diện thời hạn gói từ tên sản phẩm và trường durationDays
        assertEquals(30, RenewalReminderService.parseDurationDaysFromName("ChatGPT Plus 1M"));
        assertEquals(30, RenewalReminderService.parseDurationDaysFromName("ChatGPT Business W30"));
        assertEquals(90, RenewalReminderService.parseDurationDaysFromName("Netflix Premium 3 Tháng"));
        assertEquals(365, RenewalReminderService.parseDurationDaysFromName("Canva Pro 1 Năm"));
        assertEquals(14, RenewalReminderService.parseDurationDaysFromName("Cursor Pro 14 ngày"));
        assertNull(RenewalReminderService.parseDurationDaysFromName("ChatGPT Plus NW"));
        assertNull(RenewalReminderService.parseDurationDaysFromName("Buff 1M token Muse AI"));
        assertNull(RenewalReminderService.parseDurationDaysFromName("Netflix 4K UHD"));

        Product explicitProd = Product.builder().id(1L).name("Gói tùy chỉnh").durationDays(45).build();
        assertEquals(45, RenewalReminderService.resolveDurationDays(explicitProd));

        // Kiểm tra quét SupplierSeat + OrderTable và chống lặp mốc 3D -> 1D -> EXPIRED
        SupplierSeatRepository seatRepo = mock(SupplierSeatRepository.class);
        OrderRepository orderRepo = mock(OrderRepository.class);
        TelegramCustomerRepository customerRepo = mock(TelegramCustomerRepository.class);

        LocalDateTime now = LocalDateTime.now();

        SupplierSeat expiringSeat = SupplierSeat.builder()
                .id(1L)
                .supplierId(2L)
                .localOrderId(100L)
                .customerTelegramId(555L)
                .email("vip@example.com")
                .remoteOrderId("QT-1001")
                .status("expiring")
                .expiresAt(now.plusHours(12).toString())
                .lastExpiryNotifiedStage(null)
                .build();

        SupplierSeat alreadyNotifiedSeat = SupplierSeat.builder()
                .id(2L)
                .supplierId(2L)
                .customerTelegramId(556L)
                .email("done@example.com")
                .remoteOrderId("QT-1002")
                .status("expiring")
                .expiresAt(now.plusHours(10).toString())
                .lastExpiryNotifiedStage("1D") // Đã nhắc mốc 1D -> không nhắc lại
                .build();

        Product plus1M = Product.builder().id(20L).name("ChatGPT Plus 1M").build();
        OrderTable expiringOrder = OrderTable.builder()
                .id(200L)
                .orderCode("ORD-PLUS-200")
                .status("COMPLETED")
                .orderType("STANDARD")
                .customerTelegramId(777L)
                .customerUsername("bob")
                .createdAt(now.minusDays(28)) // 30 - 28 = còn 2 ngày -> mốc 3D
                .build();
        OrderItem orderItem = OrderItem.builder().id(1L).order(expiringOrder).product(plus1M).quantity(1).build();
        expiringOrder.setItems(List.of(orderItem));

        // Đơn trùng localOrderId=100 với expiringSeat phải bị bỏ qua để tránh báo đúp
        OrderTable duplicateSeatOrder = OrderTable.builder()
                .id(100L)
                .orderCode("ORD-SEAT-100")
                .status("COMPLETED")
                .orderType("STANDARD")
                .createdAt(now.minusDays(29))
                .items(List.of(OrderItem.builder().id(2L).product(plus1M).quantity(1).build()))
                .build();

        when(seatRepo.findAll()).thenReturn(List.of(expiringSeat, alreadyNotifiedSeat));
        when(orderRepo.findCompletedOrdersCreatedSince(any())).thenReturn(List.of(expiringOrder, duplicateSeatOrder));
        when(customerRepo.findByTelegramId(555L)).thenReturn(Optional.of(
                TelegramCustomer.builder().telegramId(555L).username("vip_user").firstName("VIP").build()));

        RenewalReminderService service = new RenewalReminderService(
                botConfig, messageSender, seatRepo, orderRepo, customerRepo, null, null);

        RenewalReminderService.ScanSummary firstRun = service.scanAndNotify(false);
        assertEquals(2, firstRun.alertsSent());
        assertEquals("1D", expiringSeat.getLastExpiryNotifiedStage());
        assertEquals("3D", expiringOrder.getRenewalNotifiedStage());

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(messageSender, times(1)).sendMessageToUser(eq(GROUP_4_RENEWAL), captor.capture());
        String msg = captor.getValue();
        assertTrue(msg.contains("vip@example.com"));
        assertTrue(msg.contains("ORD-PLUS-200"));
        assertFalse(msg.contains("done@example.com"));
        assertFalse(msg.contains("ORD-SEAT-100"));

        // Quét lại ngay -> KHÔNG gửi trùng vì các mốc đã được lưu
        RenewalReminderService.ScanSummary secondRun = service.scanAndNotify(false);
        assertEquals(0, secondRun.alertsSent());
        verify(messageSender, times(1)).sendMessageToUser(eq(GROUP_4_RENEWAL), anyString());
    }

    @Test
    void botConfig_isConfiguredAdminGroup_recognizesAllFourGroupsAndAdminDm() {
        assertTrue(botConfig.isConfiguredAdminGroup(ADMIN_DM_ID));
        assertTrue(botConfig.isConfiguredAdminGroup(GROUP_1_ORDER_ACTION));
        assertTrue(botConfig.isConfiguredAdminGroup(GROUP_2_SUPPLIER_STOCK));
        assertTrue(botConfig.isConfiguredAdminGroup(GROUP_3_WALLET));
        assertTrue(botConfig.isConfiguredAdminGroup(GROUP_4_RENEWAL));
        assertFalse(botConfig.isConfiguredAdminGroup(-1009999999999L));
    }

    private static SupplierApiDtos.RemoteProduct remoteProduct(long id, String name, int stock, long priceVnd) {
        SupplierApiDtos.RemoteProduct rp = new SupplierApiDtos.RemoteProduct();
        rp.setId(id);
        rp.setExternalProductKey(String.valueOf(id));
        rp.setName(name);
        rp.setStock(stock);
        rp.setPriceVnd(BigDecimal.valueOf(priceVnd));
        return rp;
    }
}
