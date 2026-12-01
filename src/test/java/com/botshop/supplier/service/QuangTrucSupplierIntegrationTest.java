package com.botshop.supplier.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.security.CryptoService;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.client.QuangTrucApiClient;
import com.botshop.supplier.client.RoboticvnApiClient;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.QuangTrucApiDtos;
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
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class QuangTrucSupplierIntegrationTest {

    @Mock private SupplierFulfillmentTxService txService;
    @Mock private SupplierConfigRepository supplierConfigRepository;
    @Mock private SupplierApiClient tunApiClient;
    @Mock private RoboticvnApiClient roboticvnApiClient;
    @Mock private QuangTrucApiClient quangTrucApiClient;
    @Mock private SupplierSyncService supplierSyncService;
    @Mock private BotMessageSender messageSender;
    @Mock private ProductRepository productRepository;
    @Mock private CategoryRepository categoryRepository;
    @Mock private CryptoService cryptoService;
    @Mock private StepUpAuthService stepUpAuthService;

    @Test
    void emailParserAndIdempotencyKeySanitizerFollowQuangTrucSpec() {
        QuangTrucApiClient.ParsedEmails parsed =
                QuangTrucApiClient.parseEmails("  Alice@Gmail.com, bob@test.vn\nalice@gmail.com  not-an-email ");
        assertEquals(List.of("alice@gmail.com", "bob@test.vn"), parsed.validEmails());
        assertEquals(List.of("not-an-email"), parsed.invalidTokens());

        String idem = QuangTrucApiClient.sanitizeIdempotencyKey("ORD", "ORD_A1B2C3D4");
        assertTrue(idem.matches("^[A-Za-z0-9-]{8,64}$"), "Idempotency key must match QuangTruc regex: " + idem);
    }

    @Test
    void workerCreatesQuangTrucInviteOrderAndTransitionsToPolling() {
        SupplierFulfillmentWorker worker = new SupplierFulfillmentWorker(
                txService, supplierConfigRepository, tunApiClient, new SupplierPricingService(),
                supplierSyncService, messageSender, roboticvnApiClient, quangTrucApiClient);

        SupplierConfig supplier = SupplierConfig.builder()
                .id(3L)
                .name("QuangTruc ChatGPT API")
                .providerType("QUANGTRUC")
                .baseUrl("https://api.quangtruc.me")
                .isActive(true)
                .priceIncreaseGuard("BLOCK_ON_ANY_INCREASE")
                .build();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                30L, 300L, "ORD_QT001", 3L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("363860"), new BigDecimal("450000"), null, 0,
                70L, 12L, null, 1, null, null, 88888L,
                "chatgpt_slot", null, null, "buyer@gmail.com", null, null);

        SupplierApiDtos.RemoteProduct liveService = new SupplierApiDtos.RemoteProduct();
        liveService.setExternalProductKey("chatgpt_slot");
        liveService.setName("ChatGPT Business [Slot]");
        liveService.setPriceVnd(new BigDecimal("363860"));
        liveService.setStock(20);

        QuangTrucApiDtos.CreateOrderResponse createBody = new QuangTrucApiDtos.CreateOrderResponse();
        createBody.setSuccess(true);
        createBody.setOrderId("1067845");
        createBody.setTotalCostVnd(new BigDecimal("363860"));
        createBody.setNewBalanceVnd(new BigDecimal("746140"));
        createBody.setStatus("queued");

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(supplierConfigRepository.findById(3L)).thenReturn(Optional.of(supplier));
        when(supplierSyncService.fetchQuangTrucRemoteProduct(supplier, "chatgpt_slot", true)).thenReturn(liveService);
        when(quangTrucApiClient.createOrder(supplier, "chatgpt_slot", List.of("buyer@gmail.com"), "ORD_QT001"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, createBody, "{}", null, false));

        worker.processFulfillmentOutbox();

        verify(supplierSyncService).updateCachedBalance(3L, new BigDecimal("746140"));
        verify(txService).transitionProductDeliveryToPolling(eq(job), eq("1067845"), eq(new BigDecimal("363860")), anyString());
    }

    @Test
    void workerPollsQuangTrucOrderAndCompletesWhenDelivered() {
        SupplierFulfillmentWorker worker = new SupplierFulfillmentWorker(
                txService, supplierConfigRepository, tunApiClient, new SupplierPricingService(),
                supplierSyncService, messageSender, roboticvnApiClient, quangTrucApiClient);

        SupplierConfig supplier = SupplierConfig.builder()
                .id(3L)
                .providerType("QUANGTRUC")
                .isActive(true)
                .build();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                31L, 301L, "ORD_QT002", 3L, "BUY_PRODUCT", "POLLING", "tok",
                new BigDecimal("363860"), new BigDecimal("450000"), "1067845", 2,
                71L, 12L, null, 1, null, null, 88888L,
                "chatgpt_slot", null, new BigDecimal("363860"), "buyer@gmail.com", null, null);

        QuangTrucApiDtos.DeliveryEntry entry = new QuangTrucApiDtos.DeliveryEntry();
        entry.setOrderId("1067845");
        entry.setEmail("buyer@gmail.com");
        entry.setStatus("delivered");
        entry.setExpiresAt("2026-12-28 07:30:00");

        QuangTrucApiDtos.OrderData orderData = new QuangTrucApiDtos.OrderData();
        orderData.setOrderId("1067845");
        orderData.setStatus("delivered");
        orderData.setAmountVnd(new BigDecimal("363860"));
        orderData.setDeliveries(List.of(entry));

        QuangTrucApiDtos.OrderDetailResponse detailRes = new QuangTrucApiDtos.OrderDetailResponse();
        detailRes.setSuccess(true);
        detailRes.setOrder(orderData);

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(supplierConfigRepository.findById(3L)).thenReturn(Optional.of(supplier));
        when(quangTrucApiClient.getOrderDetail(supplier, "1067845"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, detailRes, "{\"success\":true}", null, false));

        worker.processFulfillmentOutbox();

        verify(txService).completeQuangTrucOrderDone(eq(job), eq(orderData), eq(new BigDecimal("363860")), anyString());
    }

    @Test
    void workerExecutesQuangTrucThreeMonthRenewalImmediately() {
        SupplierFulfillmentWorker worker = new SupplierFulfillmentWorker(
                txService, supplierConfigRepository, tunApiClient, new SupplierPricingService(),
                supplierSyncService, messageSender, roboticvnApiClient, quangTrucApiClient);

        SupplierConfig supplier = SupplierConfig.builder()
                .id(3L)
                .providerType("QUANGTRUC")
                .isActive(true)
                .priceIncreaseGuard("BLOCK_ON_ANY_INCREASE")
                .build();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                32L, 302L, "REN_QT003", 3L, "RENEW_ACCOUNT", "PENDING", "tok",
                new BigDecimal("1091580"), new BigDecimal("1350000"), null, 0,
                72L, 12L, null, 3, null, null, 88888L,
                "chatgpt_slot", null, null, "buyer@gmail.com", "1067845", 3);

        SupplierApiDtos.RemoteProduct liveService = new SupplierApiDtos.RemoteProduct();
        liveService.setExternalProductKey("chatgpt_slot");
        liveService.setPriceVnd(new BigDecimal("363860"));
        liveService.setStock(10);

        QuangTrucApiDtos.RenewResponse renewBody = new QuangTrucApiDtos.RenewResponse();
        renewBody.setSuccess(true);
        renewBody.setOrderId("1069001");
        renewBody.setPreviousOrderId("1067845");
        renewBody.setEmail("buyer@gmail.com");
        renewBody.setMonths(3);
        renewBody.setExpiresAt("2027-03-28 07:30:00");
        renewBody.setNewBalanceVnd(new BigDecimal("200000"));

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(supplierConfigRepository.findById(3L)).thenReturn(Optional.of(supplier));
        when(supplierSyncService.fetchQuangTrucRemoteProduct(supplier, "chatgpt_slot", true)).thenReturn(liveService);
        when(quangTrucApiClient.renewAccount(supplier, "1067845", "buyer@gmail.com", 3, "REN_QT003"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, renewBody, "{\"success\":true}", null, false));

        worker.processFulfillmentOutbox();

        verify(txService).completeQuangTrucRenewalDone(eq(job), eq(renewBody), eq(new BigDecimal("1091580")), anyString());
    }

    @Test
    void importQuangTrucServiceSavesServiceKeyAndDeliveryInstructions() {
        SupplierAdminService adminService = new SupplierAdminService(
                supplierConfigRepository, productRepository, categoryRepository, tunApiClient,
                new SupplierPricingService(), supplierSyncService, cryptoService, stepUpAuthService,
                roboticvnApiClient, quangTrucApiClient);

        SupplierConfig cfg = SupplierConfig.builder()
                .id(3L)
                .name("QuangTruc ChatGPT API")
                .providerType("QUANGTRUC")
                .apiKeyEncrypted("enc-key")
                .defaultPricingMode("MARKUP_FIXED")
                .defaultMarkupValue(new BigDecimal("50000"))
                .defaultMinProfit(new BigDecimal("20000"))
                .roundingStep(1000)
                .build();
        Category cat = new Category();
        cat.setId(5L);
        cat.setName("ChatGPT");

        QuangTrucApiDtos.ServiceItem svc = new QuangTrucApiDtos.ServiceItem();
        svc.setServiceId("chatgpt_slot");
        svc.setName("ChatGPT Business [Slot]");
        svc.setPriceVnd(new BigDecimal("363860"));
        svc.setStock(37);
        svc.setOrderable(true);
        svc.setDelivery("invite");
        svc.setTerm("1 month per seat");

        List<SupplierApiDtos.RemoteProduct> mapped = QuangTrucApiClient.mapServicesToRemoteProducts(List.of(svc));

        when(supplierConfigRepository.findById(3L)).thenReturn(Optional.of(cfg));
        when(categoryRepository.findById(5L)).thenReturn(Optional.of(cat));
        when(quangTrucApiClient.getProductsNormalized(cfg))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, mapped, null, null, false));
        when(productRepository.countBySupplierIdAndExternalProductKey(3L, "chatgpt_slot")).thenReturn(0L);
        when(productRepository.existsBySlug(anyString())).thenReturn(false);

        SupplierAdminDtos.ImportRemoteProductsRequest req = new SupplierAdminDtos.ImportRemoteProductsRequest();
        req.setCategoryId(5L);
        req.setExternalKeys(List.of("chatgpt_slot"));

        SupplierAdminDtos.ImportRemoteProductsResponse res = adminService.importRemoteProducts(3L, req);

        assertEquals(1, res.getImportedCount());
        assertEquals(0, res.getSkippedCount());

        // Tạo gói thứ 2 trỏ chung mã sản phẩm nguồn với allowDuplicate = true
        when(productRepository.countBySupplierIdAndExternalProductKey(3L, "chatgpt_slot")).thenReturn(1L);
        req.setAllowDuplicate(true);
        SupplierAdminDtos.ImportRemoteProductsResponse dupRes = adminService.importRemoteProducts(3L, req);
        assertEquals(1, dupRes.getImportedCount());
        assertEquals(List.of("ChatGPT Business [Slot] (Gói 2)"), dupRes.getImportedNames());

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository, times(2)).save(captor.capture());
        Product saved = captor.getAllValues().get(0);
        assertEquals("chatgpt_slot", saved.getExternalProductKey());
        assertEquals(37, saved.getStockCount());
        assertEquals(0, new BigDecimal("414000").compareTo(saved.getPrice()));
        Product savedSecond = captor.getAllValues().get(1);
        assertEquals("chatgpt_slot", savedSecond.getExternalProductKey());
        assertEquals("ChatGPT Business [Slot] (Gói 2)", savedSecond.getName());
        assertTrue(saved.getAttributes().containsKey("Hướng dẫn sử dụng"));
    }
}
