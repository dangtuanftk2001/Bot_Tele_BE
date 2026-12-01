package com.botshop.supplier;

import com.botshop.bot.BotMessageSender;
import com.botshop.supplier.client.CanBoSoApiClient;
import com.botshop.supplier.client.LeHaiApiClient;
import com.botshop.supplier.client.QuangTrucApiClient;
import com.botshop.supplier.client.RoboticvnApiClient;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.LeHaiApiDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.supplier.service.SupplierFulfillmentTxService;
import com.botshop.supplier.service.SupplierFulfillmentWorker;
import com.botshop.supplier.service.SupplierPricingService;
import com.botshop.supplier.service.SupplierSyncService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LeHaiSupplierIntegrationTest {

    @Mock private SupplierFulfillmentTxService txService;
    @Mock private SupplierConfigRepository supplierConfigRepository;
    @Mock private SupplierApiClient tunApiClient;
    @Mock private RoboticvnApiClient roboticvnApiClient;
    @Mock private QuangTrucApiClient quangTrucApiClient;
    @Mock private CanBoSoApiClient canBoSoApiClient;
    @Mock private LeHaiApiClient leHaiApiClient;
    @Mock private SupplierSyncService supplierSyncService;
    @Mock private BotMessageSender messageSender;

    private SupplierFulfillmentWorker createWorker() {
        return new SupplierFulfillmentWorker(
                txService, supplierConfigRepository, tunApiClient, new SupplierPricingService(),
                supplierSyncService, messageSender, roboticvnApiClient, quangTrucApiClient, canBoSoApiClient, leHaiApiClient);
    }

    private SupplierConfig leHaiConfig() {
        return SupplierConfig.builder()
                .id(10L)
                .name("LeHaiPremium API")
                .providerType("LEHAIPREMIUM")
                .baseUrl("https://api.lehaipremium.me")
                .isActive(true)
                .priceIncreaseGuard("BLOCK_ON_ANY_INCREASE")
                .build();
    }

    @Test
    void normalizeBalance_handlesVndAndUsdWallets() {
        LeHaiApiDtos.BalanceResponse vnd = new LeHaiApiDtos.BalanceResponse();
        vnd.setSuccess(true);
        vnd.setWalletCurrency("VND");
        vnd.setBalance(new BigDecimal("150000"));
        vnd.setWalletStatus("active");

        SupplierApiDtos.BalanceResponse normVnd = LeHaiApiClient.normalizeBalance(vnd);
        assertTrue(normVnd.isSuccess());
        assertEquals("LeHaiPremium (VND • active)", normVnd.getUsername());
        assertEquals(0, new BigDecimal("150000").compareTo(normVnd.getBalanceVnd()));
        assertNull(normVnd.getBalanceUsdt());

        LeHaiApiDtos.BalanceResponse usd = new LeHaiApiDtos.BalanceResponse();
        usd.setSuccess(true);
        usd.setWalletCurrency("USD");
        usd.setBalance(new BigDecimal("12.5"));
        usd.setWalletStatus("active");

        SupplierApiDtos.BalanceResponse normUsd = LeHaiApiClient.normalizeBalance(usd);
        assertEquals(0, new BigDecimal("12.5").compareTo(normUsd.getBalanceUsdt()));
        assertNull(normUsd.getBalanceVnd());
    }

    @Test
    void normalizeProducts_mapsInstantRequiresEmailPromotionsAndChatGptBusiness() {
        LeHaiApiDtos.BuyerStats stats1 = new LeHaiApiDtos.BuyerStats();
        stats1.setAvailable(12);

        LeHaiApiDtos.BuyerProduct instantWithEmail = new LeHaiApiDtos.BuyerProduct();
        instantWithEmail.setId("team_invite_product");
        instantWithEmail.setProductName("<b>Team Invite</b>");
        instantWithEmail.setProductNameRaw("Team Invite");
        instantWithEmail.setDescriptionRaw("Mời 1 email");
        instantWithEmail.setWalletCurrency("VND");
        instantWithEmail.setWalletPricing(new BigDecimal("50000"));
        instantWithEmail.setUsdPricing(new BigDecimal("2.0"));
        instantWithEmail.setPurchaseType("instant");
        instantWithEmail.setRequiresCustomerEmail(true);
        instantWithEmail.setPromotions(List.of(Map.of("minQty", 5, "percent", 10)));
        instantWithEmail.setStats(stats1);

        LeHaiApiDtos.BuyerStats stats2 = new LeHaiApiDtos.BuyerStats();
        stats2.setAvailable(8);

        LeHaiApiDtos.BuyerProduct chatGptBusiness = new LeHaiApiDtos.BuyerProduct();
        chatGptBusiness.setId("chatgpt_business");
        chatGptBusiness.setProductNameRaw("ChatGPT Business 1 Tháng");
        chatGptBusiness.setWalletCurrency("VND");
        chatGptBusiness.setWalletPricing(new BigDecimal("120000"));
        chatGptBusiness.setPurchaseType("chatgpt_business");
        chatGptBusiness.setRequiresCustomerEmails(true);
        chatGptBusiness.setIsSlotProduct(true);
        chatGptBusiness.setStats(stats2);

        List<SupplierApiDtos.RemoteProduct> products = LeHaiApiClient.normalizeProducts(
                List.of(instantWithEmail, chatGptBusiness), null);

        assertEquals(2, products.size());

        SupplierApiDtos.RemoteProduct p1 = products.get(0);
        assertEquals("team_invite_product", p1.getExternalProductKey());
        assertEquals("Team Invite", p1.getName());
        assertEquals(12, p1.getStock());
        assertEquals(0, new BigDecimal("50000").compareTo(p1.getPriceVnd()));
        assertEquals(5, p1.getDiscountThreshold());
        assertEquals(0, new BigDecimal("45000").compareTo(p1.getDiscountPriceVnd()));
        assertEquals("instant", p1.getPurchaseType());
        assertTrue(p1.isRequiresCustomerEmail());
        assertFalse(p1.isRequiresCustomerEmails());
        assertFalse(p1.isManualUpgrade());

        SupplierApiDtos.RemoteProduct p2 = products.get(1);
        assertEquals("chatgpt_business", p2.getExternalProductKey());
        assertEquals("chatgpt_business", p2.getPurchaseType());
        assertTrue(p2.isRequiresCustomerEmails());
        assertFalse(p2.isManualUpgrade(), "chatgpt_business must remain automated even if isSlotProduct=true");
    }

    @Test
    void formatDeliveredAccounts_andErrorCodeHelpers() {
        LeHaiApiDtos.DeliveredAccount acc = new LeHaiApiDtos.DeliveredAccount();
        acc.setUser("acc@example.com");
        acc.setPassword("P@ss123");
        acc.setVerifyEmail("recovery@example.com");

        List<String> lines = LeHaiApiClient.formatDeliveredAccounts(List.of(acc));
        assertEquals(List.of("acc@example.com | P@ss123 | Email: recovery@example.com"), lines);

        assertEquals("DELIVERY_REQUIRES_REVIEW",
                LeHaiApiClient.extractErrorCode("{\"detail\":\"Manual review\",\"errorCode\":\"DELIVERY_REQUIRES_REVIEW\"}"));
        assertTrue(LeHaiApiClient.isRetryableErrorCode("PURCHASE_IN_PROGRESS"));
        assertTrue(LeHaiApiClient.isRetryableErrorCode("PURCHASE_TEMPORARILY_UNAVAILABLE"));
        assertFalse(LeHaiApiClient.isRetryableErrorCode("INSUFFICIENT_BALANCE"));
    }

    @Test
    void workerPurchasesInstantProductWithCustomerEmailAndCompletesFulfillment() {
        SupplierFulfillmentWorker worker = createWorker();
        SupplierConfig supplier = leHaiConfig();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                100L, 1000L, "ORD_LH001", 10L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("100000"), new BigDecimal("150000"), null, 0,
                200L, 20L, null, 2, null, null, 99999L,
                "team_invite_product", null, null, "buyer@gmail.com", null, null);

        SupplierApiDtos.RemoteProduct remote = new SupplierApiDtos.RemoteProduct();
        remote.setExternalProductKey("team_invite_product");
        remote.setName("Team Invite");
        remote.setPriceVnd(new BigDecimal("50000"));
        remote.setStock(10);
        remote.setPurchaseType("instant");
        remote.setRequiresCustomerEmail(true);

        LeHaiApiDtos.DeliveredAccount acc1 = new LeHaiApiDtos.DeliveredAccount();
        acc1.setUser("u1@test.com");
        acc1.setPassword("pw1");
        LeHaiApiDtos.DeliveredAccount acc2 = new LeHaiApiDtos.DeliveredAccount();
        acc2.setUser("u2@test.com");
        acc2.setPassword("pw2");

        LeHaiApiDtos.PurchaseResponse buyBody = new LeHaiApiDtos.PurchaseResponse();
        buyBody.setSuccess(true);
        buyBody.setWalletCurrency("VND");
        buyBody.setOrderCode("ord_lh_9001");
        buyBody.setQuantity(2);
        buyBody.setBonusQuantity(0);
        buyBody.setAmount(new BigDecimal("100000"));
        buyBody.setBalance(new BigDecimal("400000"));
        buyBody.setDeliveredAccounts(List.of(acc1, acc2));

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(supplierConfigRepository.findById(10L)).thenReturn(Optional.of(supplier));
        when(supplierSyncService.fetchLeHaiRemoteProduct(supplier, "team_invite_product", true)).thenReturn(remote);
        when(leHaiApiClient.purchaseInstant(supplier, "team_invite_product", 2, "buyer@gmail.com", "botshop-lehai-ORD_LH001"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, buyBody, "{\"success\":true}", null, false));

        worker.processFulfillmentOutbox();

        ArgumentCaptor<SupplierApiDtos.BuyResponse> buyCaptor = ArgumentCaptor.forClass(SupplierApiDtos.BuyResponse.class);
        verify(txService).completeProductFulfillment(eq(job), buyCaptor.capture(), anyString());
        SupplierApiDtos.BuyResponse captured = buyCaptor.getValue();
        assertEquals("ord_lh_9001", captured.getOrder().getOrderGroup());
        assertEquals(List.of("u1@test.com | pw1", "u2@test.com | pw2"), captured.getItems());
        assertEquals(0, new BigDecimal("400000").compareTo(captured.getNewBalance()));
    }

    @Test
    void workerHandlesChatGptBusinessTwoPhaseCreateAndTerminalCompletion() {
        SupplierFulfillmentWorker worker = createWorker();
        SupplierConfig supplier = leHaiConfig();

        SupplierFulfillmentTxService.ClaimedJob phase1Job = new SupplierFulfillmentTxService.ClaimedJob(
                101L, 1001L, "ORD_LH002", 10L, "BUY_PRODUCT", "PENDING", "tok1",
                new BigDecimal("240000"), new BigDecimal("320000"), null, 0,
                201L, 21L, null, 2, null, null, 99999L,
                "chatgpt_business", null, null, "a@gmail.com\nb@gmail.com", null, null);

        SupplierApiDtos.RemoteProduct remote = new SupplierApiDtos.RemoteProduct();
        remote.setExternalProductKey("chatgpt_business");
        remote.setName("ChatGPT Business");
        remote.setPriceVnd(new BigDecimal("120000"));
        remote.setStock(5);
        remote.setPurchaseType("chatgpt_business");
        remote.setRequiresCustomerEmails(true);

        LeHaiApiDtos.ChatGptBusinessOrderResponse accepted = new LeHaiApiDtos.ChatGptBusinessOrderResponse();
        accepted.setSuccess(true);
        accepted.setOrderCode("ord_business_202");
        accepted.setWalletCurrency("VND");
        accepted.setAmount(new BigDecimal("240000"));
        accepted.setBalance(new BigDecimal("560000"));
        accepted.setStatus("processing");
        accepted.setTerminal(false);

        when(txService.claimBatch(anyString())).thenReturn(List.of(phase1Job));
        when(supplierConfigRepository.findById(10L)).thenReturn(Optional.of(supplier));
        when(supplierSyncService.fetchLeHaiRemoteProduct(supplier, "chatgpt_business", true)).thenReturn(remote);
        when(leHaiApiClient.createChatGptBusinessOrder(
                supplier, "chatgpt_business", List.of("a@gmail.com", "b@gmail.com"), "botshop-lehai-ORD_LH002"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(202, accepted, "{\"status\":\"processing\"}", null, false));

        worker.processFulfillmentOutbox();

        verify(supplierSyncService).updateCachedBalance(10L, new BigDecimal("560000"));
        verify(txService).transitionProductDeliveryToPolling(
                eq(phase1Job), eq("ord_business_202"), eq(new BigDecimal("240000")), anyString());

        // Phase 2 polling -> terminal completed
        SupplierFulfillmentTxService.ClaimedJob phase2Job = new SupplierFulfillmentTxService.ClaimedJob(
                101L, 1001L, "ORD_LH002", 10L, "BUY_PRODUCT", "POLLING", "tok2",
                new BigDecimal("240000"), new BigDecimal("320000"), "ord_business_202", 1,
                201L, 21L, null, 2, null, null, 99999L,
                "chatgpt_business", null, new BigDecimal("240000"), "a@gmail.com\nb@gmail.com", null, null);

        LeHaiApiDtos.ChatGptBusinessOrderResponse completed = new LeHaiApiDtos.ChatGptBusinessOrderResponse();
        completed.setSuccess(true);
        completed.setOrderCode("ord_business_202");
        completed.setWalletCurrency("VND");
        completed.setStatus("completed");
        completed.setTerminal(true);

        when(txService.claimBatch(anyString())).thenReturn(List.of(phase2Job));
        when(leHaiApiClient.getChatGptBusinessOrder(supplier, "ord_business_202"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, completed, "{\"terminal\":true}", null, false));

        worker.processFulfillmentOutbox();

        verify(txService).completeLeHaiChatGptBusinessOrderDone(
                eq(phase2Job), eq(completed), eq(new BigDecimal("240000")), anyString());
    }

    @Test
    void workerRetriesPurchaseInProgressAndMarksReviewOnDeliveryRequiresReview() {
        SupplierFulfillmentWorker worker = createWorker();
        SupplierConfig supplier = leHaiConfig();

        SupplierFulfillmentTxService.ClaimedJob job1 = new SupplierFulfillmentTxService.ClaimedJob(
                102L, 1002L, "ORD_LH003", 10L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("50000"), new BigDecimal("80000"), null, 0,
                202L, 22L, null, 1, null, null, 99999L,
                "cdk_plus_1m", null, null, null, null, null);

        SupplierApiDtos.RemoteProduct remote = new SupplierApiDtos.RemoteProduct();
        remote.setExternalProductKey("cdk_plus_1m");
        remote.setName("CDK Plus");
        remote.setPriceVnd(new BigDecimal("50000"));
        remote.setStock(5);
        remote.setPurchaseType("instant");

        when(txService.claimBatch(anyString())).thenReturn(List.of(job1));
        when(supplierConfigRepository.findById(10L)).thenReturn(Optional.of(supplier));
        when(supplierSyncService.fetchLeHaiRemoteProduct(supplier, "cdk_plus_1m", true)).thenReturn(remote);
        when(leHaiApiClient.purchaseInstant(supplier, "cdk_plus_1m", 1, null, "botshop-lehai-ORD_LH003"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(
                        409, null, "{\"errorCode\":\"PURCHASE_IN_PROGRESS\",\"detail\":\"processing\"}",
                        "[PURCHASE_IN_PROGRESS] processing", false));

        worker.processFulfillmentOutbox();
        verify(txService).scheduleRetry(eq(job1), eq(5), contains("idempotency_key"));

        SupplierFulfillmentTxService.ClaimedJob job2 = new SupplierFulfillmentTxService.ClaimedJob(
                103L, 1003L, "ORD_LH004", 10L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("50000"), new BigDecimal("80000"), null, 0,
                203L, 22L, null, 1, null, null, 99999L,
                "cdk_plus_1m", null, null, null, null, null);
        when(txService.claimBatch(anyString())).thenReturn(List.of(job2));
        when(leHaiApiClient.purchaseInstant(supplier, "cdk_plus_1m", 1, null, "botshop-lehai-ORD_LH004"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(
                        409, null, "{\"errorCode\":\"DELIVERY_REQUIRES_REVIEW\",\"detail\":\"review\"}",
                        "[DELIVERY_REQUIRES_REVIEW] review", false));
        when(txService.markReviewRequired(eq(job2), contains("DELIVERY_REQUIRES_REVIEW"), isNull(), anyString()))
                .thenReturn("Alert details");

        worker.processFulfillmentOutbox();
        verify(txService).markReviewRequired(eq(job2), contains("DELIVERY_REQUIRES_REVIEW"), isNull(), anyString());
        verify(supplierSyncService).sendAdminTelegramAlert(contains("LEHAIPREMIUM"));
    }

    @Test
    void workerBlocksPriceIncreaseAndAutoRefunds() {
        SupplierFulfillmentWorker worker = createWorker();
        SupplierConfig supplier = leHaiConfig();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                104L, 1004L, "ORD_LH005", 10L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("50000"), new BigDecimal("70000"), null, 0,
                204L, 23L, null, 1, null, null, 99999L,
                "cdk_plus_1m", null, null, null, null, null);

        SupplierApiDtos.RemoteProduct increasedRemote = new SupplierApiDtos.RemoteProduct();
        increasedRemote.setExternalProductKey("cdk_plus_1m");
        increasedRemote.setName("CDK Plus");
        increasedRemote.setPriceVnd(new BigDecimal("65000"));
        increasedRemote.setStock(5);
        increasedRemote.setPurchaseType("instant");

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(supplierConfigRepository.findById(10L)).thenReturn(Optional.of(supplier));
        when(supplierSyncService.fetchLeHaiRemoteProduct(supplier, "cdk_plus_1m", true)).thenReturn(increasedRemote);

        worker.processFulfillmentOutbox();

        verify(txService).autoRefundOnSupplierFailure(
                eq(job),
                eq(SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON),
                contains("LeHaiPremium"),
                isNull(),
                eq(increasedRemote));
        verify(leHaiApiClient, never()).purchaseInstant(any(), any(), anyInt(), any(), any());
    }

    @Test
    void adminServiceDetectsLeHaiProviderFromBaseUrlAndTestsConnection() {
        var productRepo = mock(com.botshop.product.repository.ProductRepository.class);
        var catRepo = mock(com.botshop.category.repository.CategoryRepository.class);
        var crypto = mock(com.botshop.common.security.CryptoService.class);
        var stepUp = mock(com.botshop.common.security.StepUpAuthService.class);
        var adminService = new com.botshop.supplier.service.SupplierAdminService(
                supplierConfigRepository, productRepo, catRepo, tunApiClient,
                new SupplierPricingService(), supplierSyncService, crypto, stepUp,
                roboticvnApiClient, quangTrucApiClient, null, canBoSoApiClient, leHaiApiClient);

        when(crypto.encrypt("lh_secret_key")).thenReturn("ENC_KEY");
        when(supplierConfigRepository.save(any())).thenAnswer(inv -> {
            SupplierConfig c = inv.getArgument(0);
            c.setId(55L);
            return c;
        });

        var createReq = new com.botshop.supplier.dto.SupplierAdminDtos.CreateSupplierRequest();
        createReq.setBaseUrl("https://api.lehaipremium.me/");
        createReq.setApiKey("lh_secret_key");
        createReq.setIsActive(true);

        var created = adminService.createSupplier(createReq, "admin");
        assertEquals("LEHAIPREMIUM", created.getProviderType());
        assertEquals("LeHaiPremium API", created.getName());

        SupplierConfig saved = leHaiConfig();
        saved.setId(55L);
        saved.setApiKeyEncrypted("ENC_KEY");
        SupplierApiDtos.BalanceResponse bal = new SupplierApiDtos.BalanceResponse();
        bal.setSuccess(true);
        bal.setUsername("LeHaiPremium (VND • active)");
        bal.setBalanceVnd(new BigDecimal("500000"));

        when(supplierConfigRepository.findById(55L)).thenReturn(Optional.of(saved));
        when(crypto.decrypt("ENC_KEY")).thenReturn("lh_secret_key");
        when(leHaiApiClient.getBalanceWithPlainKey("https://api.lehaipremium.me", "lh_secret_key", 15000))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, bal, "{}", null, false));

        var testRes = adminService.testConnection(55L, null);
        assertTrue(testRes.isSuccess());
        assertEquals(0, new BigDecimal("500000").compareTo(testRes.getBalanceVnd()));
    }
}
