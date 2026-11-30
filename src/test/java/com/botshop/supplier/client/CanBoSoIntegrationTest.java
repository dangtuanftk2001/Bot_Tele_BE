package com.botshop.supplier.client;

import com.botshop.bot.BotMessageSender;
import com.botshop.supplier.dto.CanBoSoApiDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.supplier.service.SupplierFulfillmentTxService;
import com.botshop.supplier.service.SupplierFulfillmentWorker;
import com.botshop.supplier.service.SupplierPricingService;
import com.botshop.supplier.service.SupplierSyncService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CanBoSoIntegrationTest {

    @Test
    void normalizeBalance_handlesVndAndUsdWallets() {
        CanBoSoApiDtos.Requester req = new CanBoSoApiDtos.Requester();
        req.setChatId(1336962312L);
        req.setName("buyer_demo");

        CanBoSoApiDtos.BalanceResponse vnd = new CanBoSoApiDtos.BalanceResponse();
        vnd.setSuccess(true);
        vnd.setWalletCurrency("VND");
        vnd.setRequester(req);
        vnd.setBalance(new BigDecimal("250000"));
        vnd.setBalanceVnd(new BigDecimal("250000"));
        vnd.setUsdtBalance(BigDecimal.ZERO);

        SupplierApiDtos.BalanceResponse normVnd = CanBoSoApiClient.normalizeBalance(vnd);
        assertTrue(normVnd.isSuccess());
        assertEquals("buyer_demo", normVnd.getUsername());
        assertEquals(0, new BigDecimal("250000").compareTo(normVnd.getBalanceVnd()));

        CanBoSoApiDtos.BalanceResponse usd = new CanBoSoApiDtos.BalanceResponse();
        usd.setSuccess(true);
        usd.setWalletCurrency("USD");
        usd.setBalanceUsd(new BigDecimal("10"));
        usd.setUsdRate(new BigDecimal("27000"));

        SupplierApiDtos.BalanceResponse normUsd = CanBoSoApiClient.normalizeBalance(usd);
        assertEquals("CanBoSo", normUsd.getUsername());
        assertEquals(0, new BigDecimal("270000").compareTo(normUsd.getBalanceVnd()));
        assertEquals(0, new BigDecimal("10").compareTo(normUsd.getBalanceUsdt()));
    }

    @Test
    void normalizeProducts_mapsAccountBulkDiscountAndMarksSlotAsManualUpgrade() {
        CanBoSoApiDtos.ProductPrice price = new CanBoSoApiDtos.ProductPrice();
        price.setAmount(new BigDecimal("50000"));
        price.setCurrency("VND");

        CanBoSoApiDtos.ProductAvailability avail = new CanBoSoApiDtos.ProductAvailability();
        avail.setAvailable(15);

        CanBoSoApiDtos.ProductPromotion promo = new CanBoSoApiDtos.ProductPromotion();
        promo.setType("bulk_discount");
        promo.setMinQty(3);
        promo.setPercent(new BigDecimal("10"));

        CanBoSoApiDtos.ProductItem accItem = new CanBoSoApiDtos.ProductItem();
        accItem.setProductId("64f0c0f2b90c2b4c5a123456");
        accItem.setName("ChatGPT Plus 1M");
        accItem.setImage("/uploads/gpt.png");
        accItem.setProductType("account");
        accItem.setPrice(price);
        accItem.setAvailability(avail);
        accItem.setPromotions(List.of(promo));

        CanBoSoApiDtos.ProductItem slotItem = new CanBoSoApiDtos.ProductItem();
        slotItem.setProductId("slot_chatgpt_business");
        slotItem.setName("ChatGPT Business Slot");
        slotItem.setProductType("slot");
        slotItem.setPrice(price);
        slotItem.setAvailability(avail);

        List<SupplierApiDtos.RemoteProduct> list = CanBoSoApiClient.normalizeProducts(
                List.of(accItem, slotItem), "https://canboso.com/", null);

        assertEquals(2, list.size());
        SupplierApiDtos.RemoteProduct p1 = list.get(0);
        assertEquals("64f0c0f2b90c2b4c5a123456", p1.getExternalProductKey());
        assertEquals("https://canboso.com/uploads/gpt.png", p1.getThumbnail());
        assertEquals(15, p1.getStock());
        assertEquals(3, p1.getDiscountThreshold());
        assertEquals(0, new BigDecimal("45000").compareTo(p1.getDiscountPriceVnd()));
        assertFalse(p1.isManualUpgrade());

        SupplierApiDtos.RemoteProduct p2 = list.get(1);
        assertEquals("slot_chatgpt_business", p2.getExternalProductKey());
        assertTrue(p2.isManualUpgrade());
    }

    @Test
    void formatDeliveredAccounts_andSlidingWindowLimiter_workAsExpected() {
        CanBoSoApiDtos.DeliveredAccount acc = new CanBoSoApiDtos.DeliveredAccount();
        acc.setUser("user@example.com");
        acc.setPassword("pass123");
        acc.setVerifyEmail("recovery@example.com");
        acc.setExpiryText("30 ngày");

        List<String> formatted = CanBoSoApiClient.formatDeliveredAccounts(List.of(acc));
        assertEquals(1, formatted.size());
        assertEquals("user@example.com | pass123 | Email: recovery@example.com | HSD: 30 ngày", formatted.get(0));

        CanBoSoApiClient.SlidingWindowLimiter limiter = new CanBoSoApiClient.SlidingWindowLimiter();
        long t0 = 1_000_000L;
        assertTrue(limiter.tryAcquire(CanBoSoApiClient.RequestPriority.BACKGROUND, t0));
        limiter.recordRateLimited(t0, 12);
        assertFalse(limiter.tryAcquire(CanBoSoApiClient.RequestPriority.HIGH, t0 + 5_000L));
        assertTrue(limiter.tryAcquire(CanBoSoApiClient.RequestPriority.HIGH, t0 + 13_000L));
    }

    @Test
    void fulfillmentWorker_purchasesCanBoSoAccountAndCompletesWithCredentials() {
        SupplierFulfillmentTxService txService = mock(SupplierFulfillmentTxService.class);
        SupplierConfigRepository configRepo = mock(SupplierConfigRepository.class);
        SupplierApiClient tunClient = mock(SupplierApiClient.class);
        SupplierPricingService pricingService = new SupplierPricingService();
        SupplierSyncService syncService = mock(SupplierSyncService.class);
        BotMessageSender sender = mock(BotMessageSender.class);
        CanBoSoApiClient canBoSoClient = mock(CanBoSoApiClient.class);

        SupplierFulfillmentWorker worker = new SupplierFulfillmentWorker(
                txService, configRepo, tunClient, pricingService, syncService, sender, null, null, canBoSoClient);

        SupplierConfig supplier = SupplierConfig.builder()
                .id(9L)
                .name("CanBoSo API")
                .providerType(CanBoSoApiClient.PROVIDER_TYPE)
                .baseUrl(CanBoSoApiClient.DEFAULT_BASE_URL)
                .isActive(true)
                .priceIncreaseGuard("BLOCK_ON_LOSS")
                .build();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                100L, 200L, "ORD_CB001", 9L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("50000"), new BigDecimal("80000"), null, 0,
                300L, 400L, null, 1, null, null, 777L,
                "64f0c0f2b90c2b4c5a123456", null, null, null, null, null);

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(configRepo.findById(9L)).thenReturn(Optional.of(supplier));

        SupplierApiDtos.RemoteProduct remote = new SupplierApiDtos.RemoteProduct();
        remote.setExternalProductKey("64f0c0f2b90c2b4c5a123456");
        remote.setName("ChatGPT Plus 1M");
        remote.setPriceVnd(new BigDecimal("50000"));
        remote.setStock(10);
        when(syncService.fetchCanBoSoRemoteProduct(supplier, "64f0c0f2b90c2b4c5a123456", true)).thenReturn(remote);

        CanBoSoApiDtos.PurchaseOrderInfo orderInfo = new CanBoSoApiDtos.PurchaseOrderInfo();
        orderInfo.setOrderCode("ORDER999");
        orderInfo.setStatus("completed");
        orderInfo.setQuantity(1);
        orderInfo.setBonusQuantity(0);

        CanBoSoApiDtos.PurchasePaymentInfo payInfo = new CanBoSoApiDtos.PurchasePaymentInfo();
        payInfo.setAmount(new BigDecimal("50000"));
        payInfo.setCurrency("VND");
        payInfo.setBalance(new BigDecimal("200000"));

        CanBoSoApiDtos.DeliveredAccount acc = new CanBoSoApiDtos.DeliveredAccount();
        acc.setUser("acc@demo.com");
        acc.setPassword("secret");

        CanBoSoApiDtos.PurchaseDelivery del = new CanBoSoApiDtos.PurchaseDelivery();
        del.setAccounts(List.of(acc));

        CanBoSoApiDtos.PurchaseResponse purchaseResp = new CanBoSoApiDtos.PurchaseResponse();
        purchaseResp.setSuccess(true);
        purchaseResp.setOrder(orderInfo);
        purchaseResp.setPayment(payInfo);
        purchaseResp.setDelivery(del);

        when(canBoSoClient.purchaseAccountProduct(eq(supplier), eq("64f0c0f2b90c2b4c5a123456"), eq(1), eq("botshop-canboso-ORD_CB001")))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, purchaseResp, "{\"success\":true}", null, false));

        worker.processFulfillmentOutbox();

        ArgumentCaptor<SupplierApiDtos.BuyResponse> buyCaptor = ArgumentCaptor.forClass(SupplierApiDtos.BuyResponse.class);
        verify(txService).completeProductFulfillment(eq(job), buyCaptor.capture(), anyString());
        SupplierApiDtos.BuyResponse completed = buyCaptor.getValue();
        assertEquals("ORDER999", completed.getOrder().getOrderGroup());
        assertEquals(0, new BigDecimal("50000").compareTo(completed.getOrder().getTotalPrice()));
        assertEquals(0, new BigDecimal("200000").compareTo(completed.getNewBalance()));
        assertEquals(List.of("acc@demo.com | secret"), completed.getItems());
    }
}
