package com.botshop.crypto.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.common.security.CryptoService;
import com.botshop.common.security.EncryptedStringConverter;
import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.entity.UsdtPaymentRequest;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.model.UsdtPollingMode;
import com.botshop.crypto.repository.UsdtIncomingTxRepository;
import com.botshop.crypto.repository.UsdtPaymentConfigRepository;
import com.botshop.crypto.repository.UsdtPaymentRequestRepository;
import com.botshop.crypto.scanner.Bep20UsdtScanner;
import com.botshop.crypto.scanner.BinancePayScanner;
import com.botshop.crypto.scanner.Trc20UsdtScanner;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.order.service.OrderService;
import com.botshop.wallet.entity.Wallet;
import com.botshop.wallet.repository.WalletRepository;
import com.botshop.wallet.repository.WalletTransactionRepository;
import com.botshop.wallet.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = UsdtAdaptivePollingTest.TestApp.class)
@Import({
        CryptoService.class,
        EncryptedStringConverter.class,
        WalletService.class,
        UsdtPaymentConfigService.class,
        UsdtPaymentService.class,
        UsdtBlockchainIngestionService.class,
        UsdtInboxMatchingWorker.class
})
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:usdt_adaptive_db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.MySQLDialect",
        "spring.flyway.enabled=false",
        "app.security.encryption-key=k7t5N4b9jGvE3yR1L6xM9oP4sU2vX8zB1wY5cQ7eA3I="
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class UsdtAdaptivePollingTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan("com.botshop")
    @EnableJpaRepositories("com.botshop")
    static class TestApp {
        @Bean Bep20UsdtScanner bep20UsdtScanner() { return mock(Bep20UsdtScanner.class); }
        @Bean Trc20UsdtScanner trc20UsdtScanner() { return mock(Trc20UsdtScanner.class); }
        @Bean BinancePayScanner binancePayScanner() { return mock(BinancePayScanner.class); }
        @Bean OrderService orderService() { return mock(OrderService.class); }
        @Bean OrderCancellationService orderCancellationService() { return mock(OrderCancellationService.class); }
        @Bean NotificationService notificationService() { return mock(NotificationService.class); }
        @Bean BotMessageSender botMessageSender() { return mock(BotMessageSender.class); }
        @Bean org.springframework.security.crypto.password.PasswordEncoder passwordEncoder() {
            return new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder();
        }
    }

    static class MutableClock extends Clock {
        private Instant instant;
        private final ZoneId zone = ZoneId.systemDefault();

        MutableClock(Instant initial) {
            this.instant = initial;
        }

        void advanceMillis(long millis) {
            this.instant = this.instant.plusMillis(millis);
        }

        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }

    @Autowired UsdtPaymentConfigRepository configRepository;
    @Autowired UsdtPaymentRequestRepository requestRepository;
    @Autowired UsdtIncomingTxRepository inboxRepository;
    @Autowired TelegramCustomerRepository customerRepository;
    @Autowired WalletRepository walletRepository;
    @Autowired WalletTransactionRepository walletTransactionRepository;

    @Autowired Bep20UsdtScanner bep20Scanner;
    @Autowired Trc20UsdtScanner trc20Scanner;
    @Autowired BinancePayScanner binanceScanner;

    @Autowired UsdtBlockchainIngestionService ingestionService;
    @Autowired UsdtInboxMatchingWorker matchingWorker;
    @Autowired UsdtPaymentService paymentService;

    private MutableClock clock;

    @BeforeEach
    void setUp() {
        reset(bep20Scanner, trc20Scanner, binanceScanner);
        inboxRepository.deleteAll();
        requestRepository.deleteAll();
        configRepository.deleteAll();
        walletTransactionRepository.deleteAll();
        walletRepository.deleteAll();
        customerRepository.deleteAll();

        clock = new MutableClock(Instant.now());

        when(bep20Scanner.scanIncomingTransfers(any(), any()))
                .thenReturn(new Bep20UsdtScanner.Bep20ScanResult(List.of(), 1000L, true));
        when(trc20Scanner.scanIncomingTransfers(any(), any()))
                .thenReturn(new Trc20UsdtScanner.Trc20ScanResult(List.of(), null, true));
        when(binanceScanner.scanIncomingTransfers(any(), any()))
                .thenReturn(new BinancePayScanner.BinanceScanResult(List.of(), null, true));
    }

    private UsdtPaymentPollingScheduler newScheduler() {
        return new UsdtPaymentPollingScheduler(
                ingestionService, matchingWorker, paymentService, requestRepository, inboxRepository,
                clock, Runnable::run, 25_000L, 60_000L, 300_000L, 15L);
    }

    private UsdtPaymentConfig seedAllNetworksEnabled(Long bep20Checkpoint) {
        return configRepository.saveAndFlush(UsdtPaymentConfig.builder()
                .isEnabled(true)
                .exchangeRateVnd(new BigDecimal("25000.00"))
                .bep20Enabled(true)
                .bep20WalletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8")
                .bep20RpcUrl("https://bsc-rpc.publicnode.com")
                .bep20LastScannedBlock(bep20Checkpoint)
                .trc20Enabled(true)
                .trc20WalletAddress("TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE")
                .binanceEnabled(true)
                .binancePayId("512345678")
                .binanceApiKey("key")
                .binanceApiSecret("secret")
                .build());
    }

    private UsdtPaymentRequest createReq(String code, String network, String status, LocalDateTime expiresAt, long chatId, BigDecimal expectedUsdt) {
        return requestRepository.saveAndFlush(UsdtPaymentRequest.builder()
                .requestCode(code)
                .purpose(UsdtPaymentService.PURPOSE_DEPOSIT)
                .customerTelegramId(chatId)
                .network(network)
                .walletAddress(network.equals("BEP20") ? "0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8" : "TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE")
                .vndAmount(new BigDecimal("25000.00"))
                .exchangeRateVnd(new BigDecimal("25000.00"))
                .baseUsdtAmount(new BigDecimal("1.0000"))
                .expectedUsdtAmount(expectedUsdt)
                .status(status)
                .expiresAt(expiresAt)
                .build());
    }

    @Test
    void transitionsIndependentlyAcrossActiveRecoveryAndIdleWithCorrectIntervals() {
        seedAllNetworksEnabled(1000L);
        UsdtPaymentPollingScheduler scheduler = newScheduler();

        // 0 đơn -> tất cả mạng ở chế độ IDLE (300s), quét khởi điểm 1 lần
        scheduler.pollPendingUsdtPayments();
        assertEquals(UsdtPollingMode.IDLE, scheduler.snapshotState(UsdtNetwork.BEP20).getMode());
        assertEquals(UsdtPollingMode.IDLE, scheduler.snapshotState(UsdtNetwork.TRC20).getMode());
        assertEquals(UsdtPollingMode.IDLE, scheduler.snapshotState(UsdtNetwork.BINANCE).getMode());
        verify(bep20Scanner, times(1)).scanIncomingTransfers(any(), any());
        verify(trc20Scanner, times(1)).scanIncomingTransfers(any(), any());
        verify(binanceScanner, times(1)).scanIncomingTransfers(any(), any());

        // Chưa tới 300s -> không gọi lại scanner nào
        clock.advanceMillis(299_000L);
        scheduler.pollPendingUsdtPayments();
        verify(bep20Scanner, times(1)).scanIncomingTransfers(any(), any());

        // Đúng 300s -> quét lại ở IDLE
        clock.advanceMillis(1_000L);
        scheduler.pollPendingUsdtPayments();
        verify(bep20Scanner, times(2)).scanIncomingTransfers(any(), any());
        verify(trc20Scanner, times(2)).scanIncomingTransfers(any(), any());

        // Tạo đơn PENDING cho TRC20 (ACTIVE) và đơn vừa EXPIRED 5p trước cho BEP20 (RECOVERY); BINANCE giữ IDLE
        LocalDateTime nowLdt = LocalDateTime.ofInstant(clock.instant(), clock.getZone());
        createReq("USDT_TRC_ACT", "TRC20", "PENDING", nowLdt.plusMinutes(10), 101L, new BigDecimal("1.0011"));
        createReq("USDT_TRC_EXP", "TRC20", "EXPIRED", nowLdt.minusMinutes(2), 102L, new BigDecimal("1.0012")); // Ưu tiên ACTIVE > RECOVERY!
        createReq("USDT_BEP_REC", "BEP20", "EXPIRED", nowLdt.minusMinutes(5), 103L, new BigDecimal("1.0013"));

        // Ở +25s: TRC20 chuyển ACTIVE -> quét ngay sau 25s; BEP20 chuyển RECOVERY (chưa tới 60s); BINANCE vẫn IDLE
        clock.advanceMillis(25_000L);
        scheduler.pollPendingUsdtPayments();
        assertEquals(UsdtPollingMode.ACTIVE, scheduler.snapshotState(UsdtNetwork.TRC20).getMode());
        assertEquals(UsdtPollingMode.RECOVERY, scheduler.snapshotState(UsdtNetwork.BEP20).getMode());
        assertEquals(UsdtPollingMode.IDLE, scheduler.snapshotState(UsdtNetwork.BINANCE).getMode());
        verify(trc20Scanner, times(3)).scanIncomingTransfers(any(), any());
        verify(bep20Scanner, times(2)).scanIncomingTransfers(any(), any());
        verify(binanceScanner, times(2)).scanIncomingTransfers(any(), any());

        // Tổng +60s kể từ lần quét BEP20 trước: BEP20 quét ở RECOVERY; TRC20 quét thêm ở +25s; BINANCE chưa tới 300s
        clock.advanceMillis(35_000L);
        scheduler.pollPendingUsdtPayments();
        verify(bep20Scanner, times(3)).scanIncomingTransfers(any(), any());
        verify(trc20Scanner, times(4)).scanIncomingTransfers(any(), any());
        verify(binanceScanner, times(2)).scanIncomingTransfers(any(), any());
    }

    @Test
    void newOrderInIdleTriggersImmediateWakeupForThatNetworkOnly() {
        seedAllNetworksEnabled(2000L);
        UsdtPaymentPollingScheduler scheduler = newScheduler();

        // Quét lần đầu -> cả 3 vào IDLE (300s)
        scheduler.pollPendingUsdtPayments();
        verify(bep20Scanner, times(1)).scanIncomingTransfers(any(), any());
        verify(trc20Scanner, times(1)).scanIncomingTransfers(any(), any());

        // Mới qua 5s (đang ngủ 300s IDLE), khách tạo đơn BEP20 mới -> kích hoạt quét BEP20 NGAY!
        clock.advanceMillis(5_000L);
        LocalDateTime nowLdt = LocalDateTime.ofInstant(clock.instant(), clock.getZone());
        createReq("USDT_WAKE_1", "BEP20", "PENDING", nowLdt.plusMinutes(10), 201L, new BigDecimal("1.0021"));
        scheduler.onNewPendingRequest(UsdtNetwork.BEP20);

        assertEquals(UsdtPollingMode.ACTIVE, scheduler.snapshotState(UsdtNetwork.BEP20).getMode());
        verify(bep20Scanner, times(2)).scanIncomingTransfers(any(), any());
        // TRC20 vẫn IDLE nên KHÔNG bị quét oan
        verify(trc20Scanner, times(1)).scanIncomingTransfers(any(), any());

        // Đủ 25s tiếp theo -> BEP20 quét tiếp theo chu kỳ ACTIVE
        clock.advanceMillis(25_000L);
        scheduler.pollPendingUsdtPayments();
        verify(bep20Scanner, times(3)).scanIncomingTransfers(any(), any());
    }

    @Test
    void concurrentOrdersShareSingleNonOverlappingScanWithoutPerOrderThreads() throws Exception {
        seedAllNetworksEnabled(3000L);
        AtomicInteger concurrentScans = new AtomicInteger(0);
        AtomicInteger maxConcurrentScans = new AtomicInteger(0);
        CountDownLatch enteredScan = new CountDownLatch(1);
        CountDownLatch allowExit = new CountDownLatch(1);

        when(bep20Scanner.scanIncomingTransfers(any(), any())).thenAnswer(inv -> {
            int cur = concurrentScans.incrementAndGet();
            maxConcurrentScans.accumulateAndGet(cur, Math::max);
            enteredScan.countDown();
            allowExit.await(2, TimeUnit.SECONDS);
            concurrentScans.decrementAndGet();
            return new Bep20UsdtScanner.Bep20ScanResult(List.of(), 3005L, true);
        });

        var asyncExec = Executors.newFixedThreadPool(4);
        UsdtPaymentPollingScheduler scheduler = new UsdtPaymentPollingScheduler(
                ingestionService, matchingWorker, paymentService, requestRepository, inboxRepository,
                clock, asyncExec, 25_000L, 60_000L, 300_000L, 15L);

        LocalDateTime nowLdt = LocalDateTime.ofInstant(clock.instant(), clock.getZone());
        for (int i = 1; i <= 10; i++) {
            createReq("USDT_CONC_" + i, "BEP20", "PENDING", nowLdt.plusMinutes(10), 300L + i, new BigDecimal("1.00" + (30 + i)));
        }

        // Gọi nhiều wakeup đồng thời khi scan đầu đang chạy
        var f1 = asyncExec.submit(() -> scheduler.onNewPendingRequest(UsdtNetwork.BEP20));
        assertTrue(enteredScan.await(2, TimeUnit.SECONDS));
        for (int i = 0; i < 9; i++) {
            scheduler.onNewPendingRequest(UsdtNetwork.BEP20);
        }
        allowExit.countDown();
        f1.get(3, TimeUnit.SECONDS);
        asyncExec.shutdown();
        asyncExec.awaitTermination(3, TimeUnit.SECONDS);

        // TUYỆT ĐỐI không chồng chéo scan cycles và gom gọn 10 đơn vào tối đa 1-2 lượt (tối đa 1 coalesced check)
        assertEquals(1, maxConcurrentScans.get());
        verify(bep20Scanner, atMost(2)).scanIncomingTransfers(any(), any());
    }

    @Test
    void latePaymentAfter15MinuteRecoveryWindowStillCreditsWalletInIdleMode() {
        seedAllNetworksEnabled(4000L);
        TelegramCustomer customer = customerRepository.saveAndFlush(TelegramCustomer.builder()
                .telegramId(888001L)
                .username("late_idle_buyer")
                .firstName("Late")
                .totalOrders(0)
                .totalSpent(BigDecimal.ZERO)
                .build());
        walletRepository.saveAndFlush(Wallet.builder().customer(customer).balance(BigDecimal.ZERO).isActive(true).build());

        // Đơn đã hết hạn 40 phút trước (> 15 phút recovery window) -> scheduler ở chế độ IDLE (300s)
        LocalDateTime nowLdt = LocalDateTime.ofInstant(clock.instant(), clock.getZone());
        UsdtPaymentRequest expiredLongAgo = createReq(
                "USDT_LATE_40M", "BEP20", "EXPIRED", nowLdt.minusMinutes(40), 888001L, new BigDecimal("1.0088"));

        when(bep20Scanner.scanIncomingTransfers(any(), any())).thenReturn(new Bep20UsdtScanner.Bep20ScanResult(
                List.of(new IncomingUsdtTx("BEP20:0xlate40m:0", "0xlate40m", UsdtNetwork.BEP20,
                        new BigDecimal("1.0088"), clock.instant(), null, 4010L)),
                4015L, true
        ));

        UsdtPaymentPollingScheduler scheduler = newScheduler();
        scheduler.pollPendingUsdtPayments();

        // Tần suất là IDLE (chỉ ảnh hưởng lịch quét), nhưng giao dịch muộn VẪN được đối soát và cộng ví!
        assertEquals(UsdtPollingMode.IDLE, scheduler.snapshotState(UsdtNetwork.BEP20).getMode());
        assertEquals("LATE_CREDITED", requestRepository.findById(expiredLongAgo.getId()).orElseThrow().getStatus());
        assertEquals(0, new BigDecimal("25220.00").compareTo(
                walletRepository.findByCustomerId(customer.getId()).orElseThrow().getBalance()));
    }

    @Test
    void disabledGatewayStopsPollingAndRpcErrorsTriggerExponentialBackoffAndRestartRecovery() {
        UsdtPaymentConfig cfg = seedAllNetworksEnabled(5000L);
        LocalDateTime nowLdt = LocalDateTime.ofInstant(clock.instant(), clock.getZone());
        createReq("USDT_RST_1", "BEP20", "PENDING", nowLdt.plusMinutes(10), 901L, new BigDecimal("1.0091"));

        // Giả lập Backend restart bằng cách tạo instance Scheduler mới hoàn toàn đọc lại checkpoint 5000L từ DB
        UsdtPaymentPollingScheduler restartedScheduler = newScheduler();

        // Cho BEP20 gặp lỗi RPC liên tiếp (success=false) -> exponential backoff 50s -> 100s -> 200s
        when(bep20Scanner.scanIncomingTransfers(argThat(c -> c != null && Long.valueOf(5000L).equals(c.getBep20LastScannedBlock())), any()))
                .thenReturn(new Bep20UsdtScanner.Bep20ScanResult(List.of(), null, false));

        restartedScheduler.pollPendingUsdtPayments();
        assertEquals(UsdtPollingMode.ACTIVE, restartedScheduler.snapshotState(UsdtNetwork.BEP20).getMode());
        assertEquals(1, restartedScheduler.snapshotState(UsdtNetwork.BEP20).getConsecutiveFailures());
        verify(bep20Scanner, times(1)).scanIncomingTransfers(any(), any());

        // Ở +25s (thông thường ACTIVE là 25s) nhưng đang bị backoff 50s -> KHÔNG gọi RPC
        clock.advanceMillis(25_000L);
        restartedScheduler.pollPendingUsdtPayments();
        verify(bep20Scanner, times(1)).scanIncomingTransfers(any(), any());

        // Đủ 50s -> thử lại lần 2 -> tiếp tục lỗi -> backoff nâng lên 100s
        clock.advanceMillis(25_000L);
        restartedScheduler.pollPendingUsdtPayments();
        assertEquals(2, restartedScheduler.snapshotState(UsdtNetwork.BEP20).getConsecutiveFailures());
        verify(bep20Scanner, times(2)).scanIncomingTransfers(any(), any());

        // Sau 60s chưa đủ 100s -> vẫn chờ
        clock.advanceMillis(60_000L);
        restartedScheduler.pollPendingUsdtPayments();
        verify(bep20Scanner, times(2)).scanIncomingTransfers(any(), any());

        // Đủ 100s -> RPC phục hồi (success=true) và tiếp tục từ checkpoint 5000L -> reset failures về 0
        when(bep20Scanner.scanIncomingTransfers(any(), any()))
                .thenReturn(new Bep20UsdtScanner.Bep20ScanResult(List.of(), 5020L, true));
        clock.advanceMillis(40_000L);
        restartedScheduler.pollPendingUsdtPayments();
        assertEquals(0, restartedScheduler.snapshotState(UsdtNetwork.BEP20).getConsecutiveFailures());
        assertEquals(5020L, configRepository.findFirstByOrderByIdAsc().orElseThrow().getBep20LastScannedBlock());

        // Tắt cổng BEP20 -> ngừng quét hoàn toàn dù thời gian trôi qua
        cfg.setBep20LastScannedBlock(5020L);
        cfg.setBep20Enabled(false);
        configRepository.saveAndFlush(cfg);

        clock.advanceMillis(60_000L);
        restartedScheduler.pollPendingUsdtPayments();
        assertFalse(restartedScheduler.snapshotState(UsdtNetwork.BEP20).isEnabled());
        verify(bep20Scanner, times(3)).scanIncomingTransfers(any(), any());
    }
}
