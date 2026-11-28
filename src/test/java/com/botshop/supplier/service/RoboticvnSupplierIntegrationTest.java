package com.botshop.supplier.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.security.CryptoService;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.notification.service.NotificationService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.client.RoboticvnApiClient;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.RoboticvnApiDtos;
import com.botshop.supplier.dto.SupplierAdminDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RoboticvnSupplierIntegrationTest {

    @Mock private SupplierFulfillmentTxService txService;
    @Mock private SupplierConfigRepository supplierConfigRepository;
    @Mock private SupplierApiClient tunApiClient;
    @Mock private RoboticvnApiClient roboticvnApiClient;
    @Mock private SupplierSyncService supplierSyncService;
    @Mock private BotMessageSender messageSender;
    @Mock private ProductRepository productRepository;
    @Mock private CategoryRepository categoryRepository;
    @Mock private CryptoService cryptoService;
    @Mock private StepUpAuthService stepUpAuthService;

    @Test
    void flattenProductDetailAndFormatDeliveryCredentialsWorkCleanly() {
        RoboticvnApiDtos.ProductVariant autoVar = new RoboticvnApiDtos.ProductVariant();
        autoVar.setId("var_1m");
        autoVar.setTitle("1 Tháng");
        autoVar.setManualUpgrade(false);
        autoVar.setInStock(true);
        autoVar.setAvailableQuantity(12);
        autoVar.setPrices(Map.of("vnd", new BigDecimal("85000"), "usd", new BigDecimal("3.5")));
        autoVar.setDeliveryInstructions("Đăng nhập tại chat.openai.com");

        RoboticvnApiDtos.ProductVariant manualVar = new RoboticvnApiDtos.ProductVariant();
        manualVar.setId("var_upg");
        manualVar.setTitle("Nâng chính chủ");
        manualVar.setManualUpgrade(true);
        manualVar.setInStock(true);
        manualVar.setAvailableQuantity(5);
        manualVar.setPrices(Map.of("vnd", new BigDecimal("120000")));

        RoboticvnApiDtos.ProductDetail detail = new RoboticvnApiDtos.ProductDetail();
        detail.setId("prod_chatgpt");
        detail.setTitle("ChatGPT Plus");
        detail.setThumbnail("https://cdn.roboticvn.com/chatgpt.png");
        detail.setVariants(List.of(autoVar, manualVar));

        List<SupplierApiDtos.RemoteProduct> flattened = RoboticvnApiClient.flattenProductDetail(detail);
        assertEquals(2, flattened.size());
        assertEquals("ChatGPT Plus - 1 Tháng", flattened.get(0).getName());
        assertEquals("prod_chatgpt", flattened.get(0).getExternalProductKey());
        assertEquals("var_1m", flattened.get(0).getExternalVariantKey());
        assertEquals(12, flattened.get(0).getStock());
        assertEquals(0, new BigDecimal("85000").compareTo(flattened.get(0).getPriceVnd()));
        assertFalse(flattened.get(0).isManualUpgrade());
        assertTrue(flattened.get(1).isManualUpgrade());

        RoboticvnApiDtos.DeliveryItem di = new RoboticvnApiDtos.DeliveryItem();
        di.setAccount("user@test.com");
        di.setPassword("pass123");
        di.setAdditionalInfo("2FA=ABCDEF");
        RoboticvnApiDtos.DeliveryResponse dr = new RoboticvnApiDtos.DeliveryResponse();
        dr.setDeliveredAccounts(List.of(di));

        List<String> creds = RoboticvnApiClient.formatDeliveryCredentials(dr);
        assertEquals(List.of("user@test.com | pass123 | 2FA=ABCDEF"), creds);
    }

    @Test
    void workerBuysFromRoboticvnAndCompletesImmediatelyWhenDeliveryReady() {
        SupplierFulfillmentWorker worker = new SupplierFulfillmentWorker(
                txService, supplierConfigRepository, tunApiClient, new SupplierPricingService(),
                supplierSyncService, messageSender, roboticvnApiClient);

        SupplierConfig supplier = SupplierConfig.builder()
                .id(2L)
                .name("Roboticvn API")
                .providerType("ROBOTICVN")
                .baseUrl("https://api.roboticvn.com")
                .isActive(true)
                .priceIncreaseGuard("BLOCK_ON_ANY_INCREASE")
                .build();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                20L, 200L, "ORD_RBT01", 2L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("85000"), new BigDecimal("110000"), null, 0,
                60L, 9L, null, 1, null, null, 77777L,
                "prod_chatgpt", "var_1m", null);

        RoboticvnApiDtos.ProductQuote quote = new RoboticvnApiDtos.ProductQuote();
        quote.setProductId("prod_chatgpt");
        quote.setVariantId("var_1m");
        quote.setQuantity(1);
        quote.setUnitPrice(new BigDecimal("85000"));
        quote.setTotal(new BigDecimal("85000"));
        quote.setAvailableQuantity(10);
        quote.setCanPurchase(true);
        RoboticvnApiDtos.ProductQuoteResponse quoteRes = new RoboticvnApiDtos.ProductQuoteResponse();
        quoteRes.setData(quote);

        RoboticvnApiDtos.PaymentInfo payInfo = new RoboticvnApiDtos.PaymentInfo();
        payInfo.setMethod("wallet");
        payInfo.setAmount(new BigDecimal("85000"));
        payInfo.setCurrencyCode("vnd");
        RoboticvnApiDtos.CheckoutData checkoutData = new RoboticvnApiDtos.CheckoutData();
        checkoutData.setOrderId("order_rbt_999");
        checkoutData.setPayment(payInfo);
        RoboticvnApiDtos.CheckoutResponse checkoutRes = new RoboticvnApiDtos.CheckoutResponse();
        checkoutRes.setData(checkoutData);

        RoboticvnApiDtos.DeliveryItem di = new RoboticvnApiDtos.DeliveryItem();
        di.setAccount("acc@robotic.vn");
        di.setPassword("secret");
        RoboticvnApiDtos.DeliveryResponse deliveryRes = new RoboticvnApiDtos.DeliveryResponse();
        deliveryRes.setDeliveredAccounts(List.of(di));

        SupplierApiDtos.BalanceResponse balBody = new SupplierApiDtos.BalanceResponse();
        balBody.setSuccess(true);
        balBody.setBalanceVnd(new BigDecimal("415000"));

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(supplierConfigRepository.findById(2L)).thenReturn(Optional.of(supplier));
        when(roboticvnApiClient.quoteProductVnd(supplier, "prod_chatgpt", "var_1m", 1))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, quoteRes, "{}", null, false));
        when(roboticvnApiClient.createWalletOrderVnd(supplier, "var_1m", 1))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(201, checkoutRes, "{}", null, false));
        when(roboticvnApiClient.getOrderDelivery(supplier, "order_rbt_999"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, deliveryRes, "{\"delivered_accounts\":[]}", null, false));
        when(roboticvnApiClient.getWalletBalanceOnly(supplier))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, balBody, "{}", null, false));

        worker.processFulfillmentOutbox();

        ArgumentCaptor<SupplierApiDtos.BuyResponse> buyCaptor = ArgumentCaptor.forClass(SupplierApiDtos.BuyResponse.class);
        verify(txService).completeProductFulfillment(eq(job), buyCaptor.capture(), anyString());
        assertEquals("order_rbt_999", buyCaptor.getValue().getOrder().getOrderGroup());
        assertEquals(0, new BigDecimal("85000").compareTo(buyCaptor.getValue().getOrder().getTotalPrice()));
        assertEquals(List.of("acc@robotic.vn | secret"), buyCaptor.getValue().getItems());
        assertEquals(0, new BigDecimal("415000").compareTo(buyCaptor.getValue().getNewBalance()));
    }

    @Test
    void workerTransitionsToPollingWhenRoboticvnDeliveryNotYetReady() {
        SupplierFulfillmentWorker worker = new SupplierFulfillmentWorker(
                txService, supplierConfigRepository, tunApiClient, new SupplierPricingService(),
                supplierSyncService, messageSender, roboticvnApiClient);

        SupplierConfig supplier = SupplierConfig.builder()
                .id(2L)
                .providerType("ROBOTICVN")
                .isActive(true)
                .priceIncreaseGuard("BLOCK_ON_ANY_INCREASE")
                .build();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                21L, 201L, "ORD_RBT02", 2L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("50000"), new BigDecimal("70000"), null, 0,
                61L, 9L, null, 1, null, null, 77777L,
                "prod_1", "var_1", null);

        RoboticvnApiDtos.ProductQuote quote = new RoboticvnApiDtos.ProductQuote();
        quote.setUnitPrice(new BigDecimal("50000"));
        quote.setTotal(new BigDecimal("50000"));
        quote.setAvailableQuantity(3);
        quote.setCanPurchase(true);
        RoboticvnApiDtos.ProductQuoteResponse quoteRes = new RoboticvnApiDtos.ProductQuoteResponse();
        quoteRes.setData(quote);

        RoboticvnApiDtos.CheckoutData checkoutData = new RoboticvnApiDtos.CheckoutData();
        checkoutData.setOrderId("order_rbt_pending");
        RoboticvnApiDtos.CheckoutResponse checkoutRes = new RoboticvnApiDtos.CheckoutResponse();
        checkoutRes.setData(checkoutData);

        RoboticvnApiDtos.DeliveryResponse emptyDelivery = new RoboticvnApiDtos.DeliveryResponse();
        emptyDelivery.setDeliveredAccounts(List.of());

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(supplierConfigRepository.findById(2L)).thenReturn(Optional.of(supplier));
        when(roboticvnApiClient.quoteProductVnd(supplier, "prod_1", "var_1", 1))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, quoteRes, "{}", null, false));
        when(roboticvnApiClient.createWalletOrderVnd(supplier, "var_1", 1))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(201, checkoutRes, "{}", null, false));
        when(roboticvnApiClient.getOrderDelivery(supplier, "order_rbt_pending"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, emptyDelivery, "{}", null, false));

        worker.processFulfillmentOutbox();

        verify(txService).transitionProductDeliveryToPolling(eq(job), eq("order_rbt_pending"), eq(new BigDecimal("50000")), anyString());
        verify(txService, never()).autoRefundOnSupplierFailure(any(), any(), any(), any(), any());
    }

    @Test
    void importRoboticvnProductsSkipsManualUpgradeAndCopiesDeliveryInstructions() {
        SupplierAdminService adminService = new SupplierAdminService(
                supplierConfigRepository, productRepository, categoryRepository, tunApiClient,
                new SupplierPricingService(), supplierSyncService, cryptoService, stepUpAuthService, roboticvnApiClient);

        SupplierConfig cfg = SupplierConfig.builder()
                .id(2L)
                .name("Roboticvn API")
                .providerType("ROBOTICVN")
                .apiKeyEncrypted("enc-key")
                .defaultPricingMode("MARKUP_PERCENT")
                .defaultMarkupValue(new BigDecimal("20"))
                .defaultMinProfit(new BigDecimal("5000"))
                .roundingStep(1000)
                .build();
        Category cat = new Category();
        cat.setId(3L);
        cat.setName("AI");

        SupplierApiDtos.RemoteProduct autoRp = new SupplierApiDtos.RemoteProduct();
        autoRp.setExternalProductKey("prod_1");
        autoRp.setExternalVariantKey("var_auto");
        autoRp.setName("Gemini Advanced");
        autoRp.setPriceVnd(new BigDecimal("100000"));
        autoRp.setStock(5);
        autoRp.setThumbnail("https://cdn.roboticvn.com/gemini.png");
        autoRp.setDeliveryInstructions("Đổi mật khẩu sau khi login");
        autoRp.setManualUpgrade(false);

        SupplierApiDtos.RemoteProduct manualRp = new SupplierApiDtos.RemoteProduct();
        manualRp.setExternalProductKey("prod_1");
        manualRp.setExternalVariantKey("var_manual");
        manualRp.setName("Gemini Upgrade");
        manualRp.setPriceVnd(new BigDecimal("100000"));
        manualRp.setStock(5);
        manualRp.setManualUpgrade(true);

        when(supplierConfigRepository.findById(2L)).thenReturn(Optional.of(cfg));
        when(categoryRepository.findById(3L)).thenReturn(Optional.of(cat));
        when(roboticvnApiClient.getAllProductsFlattened(cfg))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, List.of(autoRp, manualRp), null, null, false));
        when(productRepository.findBySupplierIdAndExternalVariantKey(2L, "var_auto")).thenReturn(Optional.empty());
        when(productRepository.existsBySlug(anyString())).thenReturn(false);

        SupplierAdminDtos.ImportRemoteProductsRequest req = new SupplierAdminDtos.ImportRemoteProductsRequest();
        req.setCategoryId(3L);
        req.setExternalKeys(List.of("var_auto", "var_manual"));

        SupplierAdminDtos.ImportRemoteProductsResponse res = adminService.importRemoteProducts(2L, req);

        assertEquals(1, res.getImportedCount());
        assertEquals(1, res.getSkippedCount());

        ArgumentCaptor<Product> savedCaptor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).save(savedCaptor.capture());
        Product saved = savedCaptor.getValue();
        assertEquals("EXTERNAL_API", saved.getDeliveryMode());
        assertEquals(2L, saved.getSupplierId());
        assertEquals("prod_1", saved.getExternalProductKey());
        assertEquals("var_auto", saved.getExternalVariantKey());
        assertEquals("https://cdn.roboticvn.com/gemini.png", saved.getImageUrl());
        assertEquals("Đổi mật khẩu sau khi login", saved.getAttributes().get("Hướng dẫn sử dụng"));
        assertEquals(0, new BigDecimal("120000").compareTo(saved.getPrice()));
    }

    @Test
    void roboticvnPartialSyncDoesNotZeroOutUnresolvedProductsOnRateLimit() {
        NotificationService notificationService = mock(NotificationService.class);
        BotConfig botConfig = mock(BotConfig.class);
        SupplierSyncService syncService = new SupplierSyncService(
                supplierConfigRepository, productRepository, tunApiClient, new SupplierPricingService(),
                notificationService, messageSender, botConfig, null, roboticvnApiClient);

        SupplierConfig cfg = SupplierConfig.builder()
                .id(2L)
                .name("Roboticvn API")
                .providerType("ROBOTICVN")
                .apiKeyEncrypted("enc-key")
                .isActive(true)
                .defaultPricingMode("MARKUP_PERCENT")
                .defaultMarkupValue(new BigDecimal("20"))
                .defaultMinProfit(new BigDecimal("5000"))
                .roundingStep(1000)
                .build();

        Product resolvedProduct = Product.builder()
                .id(101L)
                .name("ChatGPT Plus")
                .deliveryMode("EXTERNAL_API")
                .supplierId(2L)
                .externalProductKey("prod_1")
                .externalVariantKey("var_1")
                .pricingMode("INHERIT_SUPPLIER")
                .stockCount(3)
                .price(new BigDecimal("100000"))
                .build();

        Product rateLimitedProduct = Product.builder()
                .id(102L)
                .name("Claude Pro")
                .deliveryMode("EXTERNAL_API")
                .supplierId(2L)
                .externalProductKey("prod_2")
                .externalVariantKey("var_2")
                .pricingMode("INHERIT_SUPPLIER")
                .stockCount(8)
                .price(new BigDecimal("200000"))
                .build();

        SupplierApiDtos.BalanceResponse bal = new SupplierApiDtos.BalanceResponse();
        bal.setSuccess(true);
        bal.setBalanceVnd(new BigDecimal("500000"));
        bal.setUsername("Robotic");

        SupplierApiDtos.RemoteProduct updatedVar1 = new SupplierApiDtos.RemoteProduct();
        updatedVar1.setExternalProductKey("prod_1");
        updatedVar1.setExternalVariantKey("var_1");
        updatedVar1.setPriceVnd(new BigDecimal("90000"));
        updatedVar1.setStock(15);

        when(supplierConfigRepository.findById(2L)).thenReturn(Optional.of(cfg));
        when(productRepository.findBySupplierId(2L)).thenReturn(List.of(resolvedProduct, rateLimitedProduct));
        when(roboticvnApiClient.getBalance(cfg))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, bal, "{}", null, false));
        when(roboticvnApiClient.getProductsByKeysDetailed(eq(cfg), anyCollection()))
                .thenReturn(new RoboticvnApiClient.BatchFetchResult(
                        List.of(updatedVar1),
                        Set.of("prod_1"),
                        "HTTP 429"));

        SupplierSyncService.SyncSummary summary = syncService.syncSupplier(2L);

        assertEquals(1, summary.syncedProducts());
        assertEquals(15, resolvedProduct.getStockCount());
        // prod_2 chưa tải được do 429 -> tuyệt đối giữ nguyên stockCount = 8, không reset về 0
        assertEquals(8, rateLimitedProduct.getStockCount());
        assertNotNull(summary.error());
        assertTrue(summary.error().contains("429"));
    }

    @Test
    void workerRetriesWhenRoboticvnQuoteReturns429InsteadOfRefundingImmediately() {
        SupplierFulfillmentWorker worker = new SupplierFulfillmentWorker(
                txService, supplierConfigRepository, tunApiClient, new SupplierPricingService(),
                supplierSyncService, messageSender, roboticvnApiClient);

        SupplierConfig supplier = SupplierConfig.builder()
                .id(2L)
                .providerType("ROBOTICVN")
                .isActive(true)
                .priceIncreaseGuard("BLOCK_ON_ANY_INCREASE")
                .build();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                22L, 202L, "ORD_RBT03", 2L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("50000"), new BigDecimal("70000"), null, 0,
                62L, 9L, null, 1, null, null, 77777L,
                "prod_1", "var_1", null);

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(supplierConfigRepository.findById(2L)).thenReturn(Optional.of(supplier));
        when(roboticvnApiClient.quoteProductVnd(supplier, "prod_1", "var_1", 1))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(429, null, "{}", "Rate limit", false));

        worker.processFulfillmentOutbox();

        verify(txService).scheduleRetry(eq(job), eq(4), contains("429"));
        verify(txService, never()).autoRefundOnSupplierFailure(any(), any(), any(), any(), any());
    }
}
