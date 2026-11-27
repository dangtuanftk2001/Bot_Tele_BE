package com.botshop.supplier.service;

import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SupplierSyncBuffPriceTest {

    @Mock
    private com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository;
    @Mock
    private com.botshop.product.repository.ProductRepository productRepository;
    @Mock
    private SupplierApiClient apiClient;
    @Mock
    private SupplierPricingService pricingService;
    @Mock
    private com.botshop.notification.service.NotificationService notificationService;
    @Mock
    private com.botshop.bot.BotMessageSender messageSender;
    @Mock
    private com.botshop.bot.BotConfig botConfig;
    @Mock
    private com.botshop.bot.BroadcastService broadcastService;

    private SupplierSyncService syncService;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        syncService = new SupplierSyncService(
                supplierConfigRepository,
                productRepository,
                apiClient,
                pricingService,
                notificationService,
                messageSender,
                botConfig,
                broadcastService
        );
    }

    @Test
    @DisplayName("probeBuffUnitCostVnd lấy đúng đơn giá 1B từ /api/buff/check")
    void probeBuffUnitCostVnd_returnsUnitCostFor1B() {
        SupplierConfig config = SupplierConfig.builder()
                .id(1L)
                .apiKeyEncrypted("enc")
                .buffEnabled(true)
                .build();

        SupplierApiDtos.BuffBreakdownItem item = new SupplierApiDtos.BuffBreakdownItem();
        item.setLineNo(1);
        item.setInviteCode("ABBADJ");
        item.setQuantityB(1);
        item.setValid(true);

        SupplierApiDtos.BuffCheckResponse body = new SupplierApiDtos.BuffCheckResponse();
        body.setSuccess(true);
        body.setSellPriceVnd(new BigDecimal("1500"));
        body.setOrdersBreakdown(List.of(item));

        when(apiClient.checkBuffOrder(config, "ABBADJ 1"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, body, "{}", null, false));

        BigDecimal unitCost = syncService.probeBuffUnitCostVnd(config);
        assertEquals(0, new BigDecimal("1500").compareTo(unitCost));
    }

    @Test
    @DisplayName("probeBuffUnitCostVnd tự fallback sang 10B và chia đều nếu 1B không hợp lệ")
    void probeBuffUnitCostVnd_fallsBackTo10BAndDivides() {
        SupplierConfig config = SupplierConfig.builder()
                .id(1L)
                .apiKeyEncrypted("enc")
                .buffEnabled(true)
                .build();

        SupplierApiDtos.BuffCheckResponse fail1B = new SupplierApiDtos.BuffCheckResponse();
        fail1B.setSuccess(false);
        fail1B.setError("Minimum 5B");

        SupplierApiDtos.BuffBreakdownItem item10 = new SupplierApiDtos.BuffBreakdownItem();
        item10.setLineNo(1);
        item10.setInviteCode("ABBADJ");
        item10.setQuantityB(10);
        item10.setValid(true);

        SupplierApiDtos.BuffCheckResponse ok10B = new SupplierApiDtos.BuffCheckResponse();
        ok10B.setSuccess(true);
        ok10B.setSellPriceVnd(new BigDecimal("15000"));
        ok10B.setOrdersBreakdown(List.of(item10));

        when(apiClient.checkBuffOrder(config, "ABBADJ 1"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(400, fail1B, "{}", "Minimum 5B", false));
        when(apiClient.checkBuffOrder(config, "ABBADJ 10"))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, ok10B, "{}", null, false));

        BigDecimal unitCost = syncService.probeBuffUnitCostVnd(config);
        assertEquals(0, new BigDecimal("1500").compareTo(unitCost));
    }

    @Test
    @DisplayName("Đồng bộ nguồn API thấy tồn kho tăng -> phát sóng Broadcast cho khách kèm số lượng tăng thêm")
    void syncSupplier_broadcastsWhenApiProductStockIncreases() {
        SupplierConfig config = SupplierConfig.builder()
                .id(1L)
                .name("TunVnMMO")
                .isActive(true)
                .apiKeyEncrypted("enc")
                .restockBroadcastEnabled(true)
                .restockCooldownMinutes(30)
                .restockBroadcastTemplate("🎉 Hàng mới về: {product_name} - {price}đ (+{stock_count})")
                .buffEnabled(false)
                .build();

        com.botshop.product.entity.Product activeProduct = com.botshop.product.entity.Product.builder()
                .id(10L)
                .name("Muse AI Pro")
                .deliveryMode("EXTERNAL_API")
                .isActive(true)
                .supplierId(1L)
                .externalProductId(69L)
                .pricingMode("FIXED")
                .price(new BigDecimal("50000"))
                .stockCount(2)
                .build();

        com.botshop.product.entity.Product cooldownProduct = com.botshop.product.entity.Product.builder()
                .id(11L)
                .name("Gói đang cooldown")
                .deliveryMode("EXTERNAL_API")
                .isActive(true)
                .supplierId(1L)
                .externalProductId(70L)
                .pricingMode("FIXED")
                .price(new BigDecimal("40000"))
                .stockCount(1)
                .lastRestockNotifiedAt(java.time.LocalDateTime.now().minusMinutes(10))
                .build();

        com.botshop.product.entity.Product inactiveProduct = com.botshop.product.entity.Product.builder()
                .id(12L)
                .name("Gói đang ẩn")
                .deliveryMode("EXTERNAL_API")
                .isActive(false)
                .supplierId(1L)
                .externalProductId(71L)
                .pricingMode("FIXED")
                .price(new BigDecimal("30000"))
                .stockCount(0)
                .build();

        SupplierApiDtos.RemoteProduct r69 = new SupplierApiDtos.RemoteProduct();
        r69.setId(69L);
        r69.setStock(12);
        r69.setPriceVnd(new BigDecimal("30000"));

        SupplierApiDtos.RemoteProduct r70 = new SupplierApiDtos.RemoteProduct();
        r70.setId(70L);
        r70.setStock(8);
        r70.setPriceVnd(new BigDecimal("25000"));

        SupplierApiDtos.RemoteProduct r71 = new SupplierApiDtos.RemoteProduct();
        r71.setId(71L);
        r71.setStock(10);
        r71.setPriceVnd(new BigDecimal("20000"));

        SupplierApiDtos.ProductsResponse prodRes = new SupplierApiDtos.ProductsResponse();
        prodRes.setSuccess(true);
        prodRes.setProducts(List.of(r69, r70, r71));

        SupplierApiDtos.BalanceResponse balRes = new SupplierApiDtos.BalanceResponse();
        balRes.setSuccess(true);
        balRes.setBalanceVnd(new BigDecimal("500000"));

        when(supplierConfigRepository.findById(1L)).thenReturn(java.util.Optional.of(config));
        when(apiClient.getProducts(config)).thenReturn(new SupplierApiClient.HttpCallResult<>(200, prodRes, "{}", null, false));
        when(apiClient.getBalance(config)).thenReturn(new SupplierApiClient.HttpCallResult<>(200, balRes, "{}", null, false));
        when(productRepository.findBySupplierId(1L)).thenReturn(List.of(activeProduct, cooldownProduct, inactiveProduct));

        syncService.syncSupplier(1L);

        // Sản phẩm 10: tăng 2 -> 12 (+10), không trong cooldown -> phát sóng với GIÁ BÁN CỦA SHOP (50,000đ) và MẪU TIN TÙY CHỈNH
        org.mockito.Mockito.verify(broadcastService).sendProductStockNotification(
                activeProduct, 10, "🎉 Hàng mới về: {product_name} - {price}đ (+{stock_count})");
        assertEquals(0, new BigDecimal("50000").compareTo(activeProduct.getPrice()));
        org.junit.jupiter.api.Assertions.assertNotNull(activeProduct.getLastRestockNotifiedAt());
        // Sản phẩm 11 (đang cooldown 10/30 phút) và 12 (đang ẩn) -> KHÔNG phát sóng
        org.mockito.Mockito.verify(broadcastService, org.mockito.Mockito.never())
                .sendProductStockNotification(org.mockito.ArgumentMatchers.eq(cooldownProduct), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(broadcastService, org.mockito.Mockito.never())
                .sendProductStockNotification(org.mockito.ArgumentMatchers.eq(inactiveProduct), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.any());
    }
}
