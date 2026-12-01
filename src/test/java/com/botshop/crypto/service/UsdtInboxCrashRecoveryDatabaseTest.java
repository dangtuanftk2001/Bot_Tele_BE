package com.botshop.crypto.service;

import com.botshop.auth.entity.RefreshSession;
import com.botshop.auth.repository.RefreshSessionRepository;
import com.botshop.auth.service.RefreshSessionService;
import com.botshop.bot.BotMessageSender;
import com.botshop.common.security.CryptoService;
import com.botshop.common.security.EncryptedStringConverter;
import com.botshop.crypto.entity.UsdtIncomingTx;
import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.entity.UsdtPaymentRequest;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.repository.UsdtIncomingTxRepository;
import com.botshop.crypto.repository.UsdtPaymentConfigRepository;
import com.botshop.crypto.repository.UsdtPaymentRequestRepository;
import com.botshop.crypto.scanner.Bep20UsdtScanner;
import com.botshop.crypto.scanner.BinancePayScanner;
import com.botshop.crypto.scanner.Trc20UsdtScanner;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.order.service.OrderService;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Kiểm thử tích hợp với database H2 (MODE=MySQL) và transaction thật:
 * - Inbox-Before-Checkpoint atomic rollback khi gặp lỗi DB
 * - Crash recovery giữa bước lưu Inbox, cộng ví, cập nhật request và retry
 * - Không bỏ qua giao dịch đến ví khi không có đơn PENDING
 * - Refresh Token Rotation + phát hiện Replay thu hồi toàn bộ chuỗi phiên
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = UsdtInboxCrashRecoveryDatabaseTest.TestApp.class)
@Import({
        CryptoService.class,
        EncryptedStringConverter.class,
        WalletService.class,
        UsdtPaymentConfigService.class,
        UsdtPaymentService.class,
        UsdtBlockchainIngestionService.class,
        UsdtInboxMatchingWorker.class,
        RefreshSessionService.class
})
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:usdt_phase1_db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.MySQLDialect",
        "spring.flyway.enabled=false",
        "app.security.encryption-key=k7t5N4b9jGvE3yR1L6xM9oP4sU2vX8zB1wY5cQ7eA3I="
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class UsdtInboxCrashRecoveryDatabaseTest {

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

    @Autowired UsdtPaymentConfigRepository configRepository;
    @Autowired UsdtPaymentRequestRepository requestRepository;
    @Autowired UsdtIncomingTxRepository inboxRepository;
    @Autowired PaymentWebhookEventRepository webhookEventRepository;
    @Autowired TelegramCustomerRepository customerRepository;
    @Autowired WalletRepository walletRepository;
    @Autowired WalletTransactionRepository walletTransactionRepository;
    @Autowired UserRepository userRepository;
    @Autowired RefreshSessionRepository refreshSessionRepository;

    @Autowired Bep20UsdtScanner bep20Scanner;
    @Autowired Trc20UsdtScanner trc20Scanner;
    @Autowired BinancePayScanner binanceScanner;
    @Autowired NotificationService notificationService;

    @Autowired UsdtBlockchainIngestionService ingestionService;
    @Autowired UsdtInboxMatchingWorker matchingWorker;
    @Autowired RefreshSessionService refreshSessionService;
    @Autowired PlatformTransactionManager txManager;

    @BeforeEach
    void cleanDb() {
        reset(bep20Scanner, trc20Scanner, binanceScanner, notificationService);
        inboxRepository.deleteAll();
        webhookEventRepository.deleteAll();
        requestRepository.deleteAll();
        configRepository.deleteAll();
        walletTransactionRepository.deleteAll();
        walletRepository.deleteAll();
        customerRepository.deleteAll();
        refreshSessionRepository.deleteAll();
        userRepository.deleteAll();
    }

    private UsdtPaymentConfig seedActiveBep20Config(Long checkpointBlock) {
        return configRepository.saveAndFlush(UsdtPaymentConfig.builder()
                .isEnabled(true)
                .exchangeRateVnd(new BigDecimal("25000.00"))
                .bep20Enabled(true)
                .bep20WalletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8")
                .bep20RpcUrl("https://bsc-rpc.publicnode.com")
                .bep20LastScannedBlock(checkpointBlock)
                .build());
    }

    @Test
    void inboxBeforeCheckpointRollsBackAtomicallyOnPersistenceFailure() {
        seedActiveBep20Config(1000L);

        // Chứa 1 tx hợp lệ và 1 tx lỗi độ dài event_id (>180 ký tự) gây lỗi SQL giữa chừng batch
        IncomingUsdtTx validTx = new IncomingUsdtTx("BEP20:0xgood1:0", "0xgood1", UsdtNetwork.BEP20,
                new BigDecimal("1.0050"), Instant.now(), null, 1020L);
        String overlongId = "BEP20:" + "x".repeat(200) + ":0";
        IncomingUsdtTx failingTx = new IncomingUsdtTx(overlongId, "0xbad", UsdtNetwork.BEP20,
                new BigDecimal("1.0051"), Instant.now(), null, 1021L);

        assertThrows(Exception.class, () ->
                ingestionService.persistBatchAndAdvanceCheckpoint(UsdtNetwork.BEP20, List.of(validTx, failingTx), 1050L));

        // ROLLBACK TOÀN BỘ: không lưu dở dang validTx và TUYỆT ĐỐI KHÔNG nâng checkpoint 1000 -> 1050!
        assertEquals(0, inboxRepository.count());
        UsdtPaymentConfig afterFail = configRepository.findFirstByOrderByIdAsc().orElseThrow();
        assertEquals(1000L, afterFail.getBep20LastScannedBlock());

        // Chạy lại batch hợp lệ -> cả Inbox và checkpoint cùng commit thành công
        int inserted = ingestionService.persistBatchAndAdvanceCheckpoint(UsdtNetwork.BEP20, List.of(validTx), 1050L);
        assertEquals(1, inserted);
        assertEquals(1, inboxRepository.count());
        assertEquals(1050L, configRepository.findFirstByOrderByIdAsc().orElseThrow().getBep20LastScannedBlock());
    }

    @Test
    void crashMidSettlementRollsBackWalletAndRetriesSafelyWithoutDoubleCredit() {
        seedActiveBep20Config(1900L);

        TelegramCustomer customer = customerRepository.saveAndFlush(TelegramCustomer.builder()
                .telegramId(777001L)
                .username("crash_tester")
                .firstName("Crash")
                .totalOrders(0)
                .totalSpent(BigDecimal.ZERO)
                .build());
        walletRepository.saveAndFlush(Wallet.builder().customer(customer).balance(BigDecimal.ZERO).isActive(true).build());

        UsdtPaymentRequest depositReq = requestRepository.saveAndFlush(UsdtPaymentRequest.builder()
                .requestCode("USDT_CRASH01")
                .purpose(UsdtPaymentService.PURPOSE_DEPOSIT)
                .customerTelegramId(777001L)
                .network("BEP20")
                .walletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8")
                .vndAmount(new BigDecimal("50000.00"))
                .exchangeRateVnd(new BigDecimal("25000.00"))
                .baseUsdtAmount(new BigDecimal("2.0000"))
                .expectedUsdtAmount(new BigDecimal("2.0055"))
                .status("PENDING")
                .expiresAt(LocalDateTime.now().plusMinutes(10))
                .build());

        when(bep20Scanner.scanIncomingTransfers(any(), any())).thenReturn(new Bep20UsdtScanner.Bep20ScanResult(
                List.of(new IncomingUsdtTx("BEP20:0xcrash_tx:1", "0xcrash_tx", UsdtNetwork.BEP20,
                        new BigDecimal("2.005500000000000000"), Instant.now(), null, 1995L)),
                2000L
        ));

        // Pha 1: Ingest vào Inbox + nâng checkpoint lên 2000
        assertEquals(1, ingestionService.ingestEnabledNetworks());
        assertEquals(2000L, configRepository.findFirstByOrderByIdAsc().orElseThrow().getBep20LastScannedBlock());

        // Pha 2 lần 1: Giả lập sập ngay sau khi gọi walletService.deposit (trước commit)!
        doThrow(new RuntimeException("Simulated crash before commit!"))
                .when(notificationService).createNotification(anyString(), anyString(), anyString(), anyString());

        matchingWorker.processPendingInbox();

        // Kiểm chứng rollback thực tế trong DB H2:
        Wallet walletAfterCrash = walletRepository.findByCustomerId(customer.getId()).orElseThrow();
        assertEquals(0, BigDecimal.ZERO.compareTo(walletAfterCrash.getBalance()),
                "Ví phải rollback về 0đ khi transaction settlement bị crash!");
        UsdtPaymentRequest reqAfterCrash = requestRepository.findById(depositReq.getId()).orElseThrow();
        assertEquals("PENDING", reqAfterCrash.getStatus());

        UsdtIncomingTx inboxAfterCrash = inboxRepository.findByEventId("BEP20:0xcrash_tx:1").orElseThrow();
        assertEquals("NEW", inboxAfterCrash.getStatus());
        assertEquals(1, inboxAfterCrash.getRetryCount());

        // Giả lập hết thời gian backoff & hệ thống phục hồi
        inboxAfterCrash.setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        inboxRepository.saveAndFlush(inboxAfterCrash);
        reset(notificationService);

        // Pha 2 lần 2: Retry thành công -> cộng đúng 1 lần 50,000đ
        int handled = matchingWorker.processPendingInbox();
        assertEquals(1, handled);

        Wallet walletAfterRecovery = walletRepository.findByCustomerId(customer.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("50000.00").compareTo(walletAfterRecovery.getBalance()));
        assertEquals("PAID", requestRepository.findById(depositReq.getId()).orElseThrow().getStatus());
        assertEquals("SETTLED", inboxRepository.findByEventId("BEP20:0xcrash_tx:1").orElseThrow().getStatus());

        // Chạy lần 3 (idempotent): không cộng thêm đồng nào
        assertEquals(0, matchingWorker.processPendingInbox());
        assertEquals(0, new BigDecimal("50000.00").compareTo(
                walletRepository.findByCustomerId(customer.getId()).orElseThrow().getBalance()));
    }

    @Test
    void incomingTransferWithZeroPendingOrdersIsNotSkippedAndRoutesToManualReview() {
        seedActiveBep20Config(3000L);
        assertEquals(0, requestRepository.count());

        when(bep20Scanner.scanIncomingTransfers(any(), any())).thenReturn(new Bep20UsdtScanner.Bep20ScanResult(
                List.of(new IncomingUsdtTx("BEP20:0xdirect_wallet:0", "0xdirect_wallet", UsdtNetwork.BEP20,
                        new BigDecimal("12.34"), Instant.now(), null, 3010L)),
                3015L
        ));

        // 0 đơn PENDING nhưng vẫn phải quét và lưu Inbox!
        assertEquals(1, ingestionService.ingestEnabledNetworks());
        assertEquals(3015L, configRepository.findFirstByOrderByIdAsc().orElseThrow().getBep20LastScannedBlock());

        // Matching worker đưa sang REVIEW_REQUIRED + PaymentWebhookEvent để Admin đối soát
        assertEquals(1, matchingWorker.processPendingInbox());
        assertEquals("REVIEW_REQUIRED",
                inboxRepository.findByEventId("BEP20:0xdirect_wallet:0").orElseThrow().getStatus());
        PaymentWebhookEvent ev = webhookEventRepository.findAll().get(0);
        assertEquals("REVIEW_REQUIRED", ev.getStatus());
        assertEquals("UNMATCHED_USDT_TRANSFER", ev.getErrorCode());
    }

    @Test
    void refreshTokenRotationRevokesEntireFamilyOnReplayAttack() {
        User admin = userRepository.saveAndFlush(User.builder()
                .username("admin_sec")
                .password("$2a$10$dummy")
                .role(Role.ADMIN)
                .isActive(true)
                .isDeleted(false)
                .build());

        String r1 = refreshSessionService.issueNewSession(admin);
        RefreshSessionService.RotationResult rotated = refreshSessionService.rotateSession(r1);
        String r2 = rotated.newRefreshToken();
        assertNotEquals(r1, r2);

        // Kiểm tra DB không lưu plaintext token mà lưu SHA-256
        RefreshSession s1 = refreshSessionRepository.findByTokenHash(RefreshSessionService.sha256Hex(r1)).orElseThrow();
        assertNotNull(s1.getRevokedAt());
        assertEquals(RefreshSessionService.sha256Hex(r2), s1.getReplacedByHash());

        // Kẻ tấn công replay R1 -> phát hiện reuse và thu hồi LUÔN R2 cùng family!
        RefreshSessionService.InvalidRefreshSessionException reuseEx = assertThrows(
                RefreshSessionService.InvalidRefreshSessionException.class,
                () -> refreshSessionService.rotateSession(r1));
        assertTrue(reuseEx.isCompromised());

        // R2 hợp lệ trước đó cũng bị vô hiệu hóa ngay lập tức!
        assertThrows(RefreshSessionService.InvalidRefreshSessionException.class,
                () -> refreshSessionService.rotateSession(r2));
    }

    @Test
    void staleProcessingLeaseAfterWorkerCrashIsReclaimedAndSettledOnce() {
        seedActiveBep20Config(4000L);

        TelegramCustomer customer = customerRepository.saveAndFlush(TelegramCustomer.builder()
                .telegramId(777002L)
                .username("lease_tester")
                .firstName("Lease")
                .totalOrders(0)
                .totalSpent(BigDecimal.ZERO)
                .build());
        walletRepository.saveAndFlush(Wallet.builder().customer(customer).balance(BigDecimal.ZERO).isActive(true).build());

        requestRepository.saveAndFlush(UsdtPaymentRequest.builder()
                .requestCode("USDT_LEASE01")
                .purpose(UsdtPaymentService.PURPOSE_DEPOSIT)
                .customerTelegramId(777002L)
                .network("BEP20")
                .walletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8")
                .vndAmount(new BigDecimal("25000.00"))
                .exchangeRateVnd(new BigDecimal("25000.00"))
                .baseUsdtAmount(new BigDecimal("1.0000"))
                .expectedUsdtAmount(new BigDecimal("1.0077"))
                .status("PENDING")
                .expiresAt(LocalDateTime.now().plusMinutes(10))
                .build());

        // Giả lập worker cũ giữ lock PROCESSING rồi bị sập JVM làm lease quá hạn 5 phút trước
        inboxRepository.saveAndFlush(UsdtIncomingTx.builder()
                .eventId("BEP20:0xstale_lease:0")
                .rawTxHash("0xstale_lease")
                .network("BEP20")
                .amountUsdt(new BigDecimal("1.0077"))
                .txTimestamp(LocalDateTime.now())
                .blockNumber(4005L)
                .status("PROCESSING")
                .lockToken("dead-worker-uuid")
                .lockedUntil(LocalDateTime.now().minusMinutes(5))
                .retryCount(0)
                .nextAttemptAt(LocalDateTime.now().minusMinutes(6))
                .build());

        int handled = matchingWorker.processPendingInbox();
        assertEquals(1, handled);

        assertEquals("SETTLED", inboxRepository.findByEventId("BEP20:0xstale_lease:0").orElseThrow().getStatus());
        assertEquals(0, new BigDecimal("25000.00").compareTo(
                walletRepository.findByCustomerId(customer.getId()).orElseThrow().getBalance()));
    }
}
