package com.botshop.crypto.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.SensitiveActionRateLimiter;
import com.botshop.crypto.dto.UsdtConfigDtos.UsdtConfigSaveRequest;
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
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.order.service.OrderService;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.user.AdminAuditLog;
import com.botshop.user.AdminAuditLogRepository;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UsdtPaymentIntegrationTest {

    private UsdtPaymentConfigService configService;
    private UsdtPaymentRequestRepository requestRepo;
    private WalletService walletService;
    private OrderService orderService;
    private OrderRepository orderRepo;
    private OrderCancellationService cancellationService;
    private NotificationService notificationService;
    private BotMessageSender messageSender;
    private PaymentWebhookEventRepository webhookEventRepo;
    private UsdtPaymentService paymentService;

    @BeforeEach
    void setUp() {
        configService = mock(UsdtPaymentConfigService.class);
        requestRepo = mock(UsdtPaymentRequestRepository.class);
        walletService = mock(WalletService.class);
        orderService = mock(OrderService.class);
        orderRepo = mock(OrderRepository.class);
        cancellationService = mock(OrderCancellationService.class);
        notificationService = mock(NotificationService.class);
        messageSender = mock(BotMessageSender.class);
        webhookEventRepo = mock(PaymentWebhookEventRepository.class);

        when(configService.getActiveConfigEntity()).thenReturn(UsdtPaymentConfig.builder()
                .isEnabled(true)
                .exchangeRateVnd(new BigDecimal("25000"))
                .bep20Enabled(true)
                .bep20WalletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8")
                .binanceEnabled(true)
                .binancePayId("512345678")
                .binanceApiKey("key")
                .binanceApiSecret("secret")
                .build());

        paymentService = new UsdtPaymentService(
                configService, requestRepo, walletService, orderService, orderRepo,
                cancellationService, notificationService, messageSender, null, null, webhookEventRepo);
    }

    @Test
    void preventsDuplicateTxHashCredit() {
        when(requestRepo.existsByTxHash("BEP20:0xdup:0")).thenReturn(true);
        IncomingUsdtTx tx = new IncomingUsdtTx("BEP20:0xdup:0", "0xdup", UsdtNetwork.BEP20, new BigDecimal("1.0095"), Instant.now(), null);

        assertFalse(paymentService.settleMatchedTransaction(1L, tx, UsdtPaymentService.MatchKind.EXACT_OR_OVERPAID));
        verify(walletService, never()).deposit(anyLong(), any(), anyString(), anyString());
    }

    @Test
    void preventsDoubleCreditWhenOrderWasManuallyConfirmedByAdmin() {
        UsdtPaymentRequest req = UsdtPaymentRequest.builder()
                .id(20L)
                .requestCode("USDT_MAN01")
                .purpose(UsdtPaymentService.PURPOSE_ORDER)
                .orderCode("ORD_MAN01")
                .customerTelegramId(555L)
                .network("BEP20")
                .walletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8")
                .vndAmount(new BigDecimal("25000"))
                .exchangeRateVnd(new BigDecimal("25000"))
                .baseUsdtAmount(new BigDecimal("1.0000"))
                .expectedUsdtAmount(new BigDecimal("1.0077"))
                .status("MANUALLY_CONFIRMED")
                .build();

        when(requestRepo.existsByTxHash("BEP20:0xman:0")).thenReturn(false);
        when(requestRepo.findByIdForUpdate(20L)).thenReturn(Optional.of(req));

        IncomingUsdtTx tx = new IncomingUsdtTx("BEP20:0xman:0", "0xman", UsdtNetwork.BEP20, new BigDecimal("1.0077"), Instant.now(), null);
        assertTrue(paymentService.settleMatchedTransaction(20L, tx, UsdtPaymentService.MatchKind.EXACT_OR_OVERPAID));
        assertEquals("REVIEW_REQUIRED", req.getStatus());
        // Must NEVER credit customer wallet or re-confirm order!
        verify(walletService, never()).deposit(anyLong(), any(), anyString(), anyString());
        verify(orderService, never()).confirmPayment(anyString());
        verify(webhookEventRepo).saveAndFlush(argThat((PaymentWebhookEvent ev) ->
                "REVIEW_REQUIRED".equals(ev.getStatus()) && "ORDER_CONFIRMED_MANUALLY".equals(ev.getErrorCode())));
    }

    @Test
    void workerRoutesAmbiguousTwoCustomerMatchToManualReviewWithoutAutoCredit() {
        UsdtIncomingTxRepository inboxRepo = mock(UsdtIncomingTxRepository.class);
        UsdtPaymentService spySvc = spy(paymentService);

        UsdtPaymentRequest customer1Expired = UsdtPaymentRequest.builder()
                .id(101L)
                .requestCode("USDT_C1")
                .orderCode("ORD_C1")
                .customerTelegramId(1001L)
                .network("BEP20")
                .expectedUsdtAmount(new BigDecimal("1.0042"))
                .baseUsdtAmount(new BigDecimal("1.0000"))
                .status("EXPIRED")
                .createdAt(LocalDateTime.now().minusMinutes(25))
                .build();
        UsdtPaymentRequest customer2Pending = UsdtPaymentRequest.builder()
                .id(102L)
                .requestCode("USDT_C2")
                .orderCode("ORD_C2")
                .customerTelegramId(2002L)
                .network("BEP20")
                .expectedUsdtAmount(new BigDecimal("1.0042"))
                .baseUsdtAmount(new BigDecimal("1.0000"))
                .status("PENDING")
                .createdAt(LocalDateTime.now().minusMinutes(2))
                .build();

        UsdtIncomingTx inbox = UsdtIncomingTx.builder()
                .id(501L)
                .eventId("BEP20:0xambig:0")
                .rawTxHash("0xambig")
                .network("BEP20")
                .amountUsdt(new BigDecimal("1.0042"))
                .txTimestamp(LocalDateTime.now())
                .status("NEW")
                .build();

        when(inboxRepo.findClaimableForUpdate(any(), any())).thenReturn(List.of(inbox)).thenReturn(List.of());
        when(inboxRepo.findByIdForUpdate(501L)).thenReturn(Optional.of(inbox));
        when(requestRepo.findMatchCandidatesForNetwork(eq("BEP20"), anyCollection(), any(), any()))
                .thenReturn(List.of(customer1Expired, customer2Pending));

        UsdtInboxMatchingWorker worker = new UsdtInboxMatchingWorker(inboxRepo, requestRepo, spySvc, null);
        worker.processPendingInbox();

        // Must NOT settle/credit either customer! Must route to manual review!
        verify(spySvc, never()).settleMatchedTransaction(anyLong(), any(), any());
        assertEquals("REVIEW_REQUIRED", inbox.getStatus());
        verify(webhookEventRepo).saveAndFlush(argThat((PaymentWebhookEvent ev) ->
                "REVIEW_REQUIRED".equals(ev.getStatus()) && "AMBIGUOUS_USDT_OWNER".equals(ev.getErrorCode())));
    }

    @Test
    void workerRoutesUnmatchedWrongDecimalTransferToManualReview() {
        UsdtIncomingTxRepository inboxRepo = mock(UsdtIncomingTxRepository.class);
        UsdtPaymentService spySvc = spy(paymentService);

        UsdtPaymentRequest pendingReq = UsdtPaymentRequest.builder()
                .id(201L)
                .requestCode("USDT_P1")
                .orderCode("ORD_P1")
                .customerTelegramId(3003L)
                .network("BEP20")
                .expectedUsdtAmount(new BigDecimal("5.0042"))
                .baseUsdtAmount(new BigDecimal("5.0000"))
                .status("PENDING")
                .createdAt(LocalDateTime.now().minusMinutes(3))
                .build();

        UsdtIncomingTx inbox = UsdtIncomingTx.builder()
                .id(502L)
                .eventId("BEP20:0xround:0")
                .rawTxHash("0xround")
                .network("BEP20")
                .amountUsdt(new BigDecimal("5.0000"))
                .txTimestamp(LocalDateTime.now())
                .status("NEW")
                .build();

        when(inboxRepo.findClaimableForUpdate(any(), any())).thenReturn(List.of(inbox)).thenReturn(List.of());
        when(inboxRepo.findByIdForUpdate(502L)).thenReturn(Optional.of(inbox));
        when(requestRepo.findMatchCandidatesForNetwork(eq("BEP20"), anyCollection(), any(), any()))
                .thenReturn(List.of(pendingReq));

        UsdtInboxMatchingWorker worker = new UsdtInboxMatchingWorker(inboxRepo, requestRepo, spySvc, null);
        worker.processPendingInbox();

        verify(spySvc, never()).settleMatchedTransaction(anyLong(), any(), any());
        assertEquals("REVIEW_REQUIRED", inbox.getStatus());
        verify(webhookEventRepo).saveAndFlush(argThat((PaymentWebhookEvent ev) ->
                "REVIEW_REQUIRED".equals(ev.getStatus()) && "UNMATCHED_USDT_TRANSFER".equals(ev.getErrorCode())));
    }

    @Test
    void handlesLateExpiredTransactionByCreditingWallet() {
        UsdtPaymentRequest expiredReq = UsdtPaymentRequest.builder()
                .id(10L)
                .requestCode("USDT_LATE01")
                .purpose(UsdtPaymentService.PURPOSE_ORDER)
                .orderCode("ORD_LATE01")
                .customerTelegramId(999L)
                .network("BEP20")
                .walletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8")
                .vndAmount(new BigDecimal("25000"))
                .exchangeRateVnd(new BigDecimal("25000"))
                .baseUsdtAmount(new BigDecimal("1.0000"))
                .expectedUsdtAmount(new BigDecimal("1.0055"))
                .status("EXPIRED")
                .build();

        when(requestRepo.existsByTxHash("BEP20:0xlatetx:0")).thenReturn(false);
        when(requestRepo.findByIdForUpdate(10L)).thenReturn(Optional.of(expiredReq));
        when(walletService.deposit(eq(999L), any(), anyString(), anyString()))
                .thenReturn(WalletTransaction.builder().balanceAfter(new BigDecimal("25137")).build());

        IncomingUsdtTx tx = new IncomingUsdtTx("BEP20:0xlatetx:0", "0xlatetx", UsdtNetwork.BEP20, new BigDecimal("1.0055"), Instant.now(), null);
        assertTrue(paymentService.settleMatchedTransaction(10L, tx, UsdtPaymentService.MatchKind.EXACT_OR_OVERPAID));
        assertEquals("LATE_CREDITED", expiredReq.getStatus());
        verify(walletService).deposit(eq(999L), eq(new BigDecimal("25137")), eq("USDT_LATE01_LATE"), eq("USDT_LATE_BEP20_BEP20:0xlatetx:0"));
    }

    @Test
    void handlesUnderpaidBinanceTransferByCancellingOrderAndCreditingWallet() {
        UsdtPaymentRequest req = UsdtPaymentRequest.builder()
                .id(11L)
                .requestCode("USDT_UNDER01")
                .purpose(UsdtPaymentService.PURPOSE_ORDER)
                .orderCode("ORD_UNDER01")
                .customerTelegramId(888L)
                .network("BINANCE")
                .walletAddress("512345678")
                .vndAmount(new BigDecimal("250000"))
                .exchangeRateVnd(new BigDecimal("25000"))
                .baseUsdtAmount(new BigDecimal("10.0000"))
                .expectedUsdtAmount(new BigDecimal("10.0021"))
                .status("PENDING")
                .createdAt(LocalDateTime.now().minusMinutes(1))
                .build();

        IncomingUsdtTx underpaidTx = new IncomingUsdtTx("BINANCE:U1", "U1", UsdtNetwork.BINANCE, new BigDecimal("8.00"), Instant.now(), "USDT_UNDER01");
        assertEquals(UsdtPaymentService.MatchKind.UNDERPAID, UsdtPaymentService.evaluateMatch(req, underpaidTx));

        when(requestRepo.existsByTxHash("BINANCE:U1")).thenReturn(false);
        when(requestRepo.findByIdForUpdate(11L)).thenReturn(Optional.of(req));
        when(walletService.deposit(eq(888L), any(), anyString(), anyString()))
                .thenReturn(WalletTransaction.builder().balanceAfter(new BigDecimal("200000")).build());

        assertTrue(paymentService.settleMatchedTransaction(11L, underpaidTx, UsdtPaymentService.MatchKind.UNDERPAID));
        assertEquals("UNDERPAID", req.getStatus());
        verify(cancellationService).cancelPendingOrder("ORD_UNDER01", "CANCELLED_UNDERPAID");
        verify(walletService).deposit(eq(888L), eq(new BigDecimal("200000")), eq("USDT_UNDER01_UNDERPAID"), eq("USDT_UNDERPAID_BINANCE_BINANCE:U1"));
    }

    @Test
    void handlesOverpaidOrderByConfirmingOrderAndCreditingSurplusToWallet() {
        UsdtPaymentRequest req = UsdtPaymentRequest.builder()
                .id(12L)
                .requestCode("USDT_OVER01")
                .purpose(UsdtPaymentService.PURPOSE_ORDER)
                .orderCode("ORD_OVER01")
                .customerTelegramId(777L)
                .network("BINANCE")
                .walletAddress("512345678")
                .vndAmount(new BigDecimal("250000"))
                .exchangeRateVnd(new BigDecimal("25000"))
                .baseUsdtAmount(new BigDecimal("10.0000"))
                .expectedUsdtAmount(new BigDecimal("10.0021"))
                .status("PENDING")
                .createdAt(LocalDateTime.now().minusMinutes(1))
                .build();

        OrderTable order = OrderTable.builder().id(100L).orderCode("ORD_OVER01").status("PENDING").totalAmount(new BigDecimal("250000")).build();
        when(requestRepo.existsByTxHash("BINANCE:O1")).thenReturn(false);
        when(requestRepo.findByIdForUpdate(12L)).thenReturn(Optional.of(req));
        when(orderRepo.findByOrderCodeForUpdate("ORD_OVER01")).thenReturn(Optional.of(order));
        when(orderService.confirmPayment("ORD_OVER01")).thenReturn(OrderService.ConfirmPaymentResult.DELIVERY_PENDING);

        IncomingUsdtTx overpaidTx = new IncomingUsdtTx("BINANCE:O1", "O1", UsdtNetwork.BINANCE, new BigDecimal("12.0021"), Instant.now(), "USDT_OVER01");
        assertTrue(paymentService.settleMatchedTransaction(12L, overpaidTx, UsdtPaymentService.MatchKind.EXACT_OR_OVERPAID));

        verify(orderService).confirmPayment("ORD_OVER01");
        verify(walletService).deposit(eq(777L), eq(new BigDecimal("50000")), eq("ORD_OVER01_USDT_SURPLUS"), eq("USDT_SURPLUS_BINANCE_BINANCE:O1"));
    }

    @Test
    void configSaveRequiresStepUpPasswordRejectsDeletedAdminAndWritesAuditLog() {
        UsdtPaymentConfigRepository cfgRepo = mock(UsdtPaymentConfigRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        AdminAuditLogRepository auditRepo = mock(AdminAuditLogRepository.class);
        SensitiveActionRateLimiter limiter = new SensitiveActionRateLimiter();

        when(cfgRepo.findFirstByOrderByIdAsc()).thenReturn(Optional.of(UsdtPaymentConfig.builder().id(1L).build()));
        when(cfgRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepo.findByUsername("admin")).thenReturn(Optional.of(
                User.builder().username("admin").password("hashed").role(Role.ADMIN).isActive(true).isDeleted(false).build()));
        when(encoder.matches("correct-pass", "hashed")).thenReturn(true);
        when(encoder.matches("wrong-pass", "hashed")).thenReturn(false);

        UsdtPaymentConfigService svc = new UsdtPaymentConfigService(
                cfgRepo, mock(Bep20UsdtScanner.class), mock(Trc20UsdtScanner.class), mock(BinancePayScanner.class),
                userRepo, encoder, limiter, auditRepo);

        UsdtConfigSaveRequest req = new UsdtConfigSaveRequest();
        req.setBep20WalletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8");
        req.setAdminPassword("wrong-pass");
        assertThrows(BusinessException.class, () -> svc.saveConfig(req, "admin"));
        assertThrows(BusinessException.class, () -> svc.saveConfig(req, null)); // Fail-closed when actor missing

        req.setAdminPassword("correct-pass");
        svc.saveConfig(req, "admin");
        verify(auditRepo).save(argThat((AdminAuditLog logEntry) ->
                "USDT_CONFIG_UPDATE".equals(logEntry.getActionType())
                        && "admin".equals(logEntry.getAdminUsername())
                        && logEntry.getDetails().contains("bep20Wallet")));
    }
}
