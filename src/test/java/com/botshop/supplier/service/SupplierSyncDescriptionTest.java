package com.botshop.supplier.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BroadcastService;
import com.botshop.notification.service.NotificationService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SupplierSyncDescriptionTest {

    @Mock
    private SupplierConfigRepository supplierConfigRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private SupplierApiClient apiClient;
    @Mock
    private SupplierPricingService pricingService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private BotMessageSender messageSender;
    @Mock
    private BotConfig botConfig;
    @Mock
    private BroadcastService broadcastService;

    private SupplierSyncService syncService;

    @BeforeEach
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
    @DisplayName("applyRemoteProductToLocal cập nhật mô tả mới từ nguồn khi khác rỗng")
    void applyRemoteProductToLocal_updatesDescriptionWhenPresent() {
        SupplierConfig config = SupplierConfig.builder().id(1L).build();
        Product product = Product.builder()
                .id(10L)
                .description("Mô tả cũ")
                .pricingMode("FIXED")
                .price(new BigDecimal("50000"))
                .build();
        SupplierApiDtos.RemoteProduct remote = new SupplierApiDtos.RemoteProduct();
        remote.setDescription("  Mô tả mới từ nguồn  ");
        remote.setStock(5);
        remote.setPriceVnd(new BigDecimal("40000"));

        syncService.applyRemoteProductToLocal(product, config, remote, LocalDateTime.now());

        assertEquals("Mô tả mới từ nguồn", product.getDescription());
    }

    @Test
    @DisplayName("applyRemoteProductToLocal giữ nguyên mô tả cũ nếu nguồn trả null/rỗng")
    void applyRemoteProductToLocal_preservesDescriptionWhenRemoteBlank() {
        SupplierConfig config = SupplierConfig.builder().id(1L).build();
        Product product = Product.builder()
                .id(10L)
                .description("Mô tả hiện có")
                .pricingMode("FIXED")
                .price(new BigDecimal("50000"))
                .build();
        SupplierApiDtos.RemoteProduct remote = new SupplierApiDtos.RemoteProduct();
        remote.setDescription("   ");
        remote.setStock(5);
        remote.setPriceVnd(new BigDecimal("40000"));

        syncService.applyRemoteProductToLocal(product, config, remote, LocalDateTime.now());

        assertEquals("Mô tả hiện có", product.getDescription());
    }

    @Test
    @DisplayName("refreshProductLiveIfExternal lưu product khi chỉ có mô tả thay đổi")
    void refreshProductLiveIfExternal_savesProductWhenOnlyDescriptionChanged() {
        SupplierConfig config = SupplierConfig.builder()
                .id(1L)
                .isActive(true)
                .apiKeyEncrypted("enc")
                .build();
        Product product = Product.builder()
                .id(10L)
                .supplierId(1L)
                .deliveryMode("EXTERNAL_API")
                .externalProductId(100L)
                .description("Mô tả cũ")
                .stockCount(5)
                .supplierCostPrice(new BigDecimal("40000"))
                .pricingMode("FIXED")
                .price(new BigDecimal("50000"))
                .build();
        SupplierApiDtos.RemoteProduct remote = new SupplierApiDtos.RemoteProduct();
        remote.setId(100L);
        remote.setDescription("Mô tả mới cập nhật");
        remote.setStock(5);
        remote.setPriceVnd(new BigDecimal("40000"));

        SupplierApiDtos.ProductsResponse response = new SupplierApiDtos.ProductsResponse();
        response.setSuccess(true);
        response.setProducts(List.of(remote));

        when(supplierConfigRepository.findById(1L)).thenReturn(Optional.of(config));
        when(apiClient.getProducts(config))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, response, "{}", null, false));
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));

        Product result = syncService.refreshProductLiveIfExternal(product, true);

        assertEquals("Mô tả mới cập nhật", result.getDescription());
        verify(productRepository).save(product);
    }
}
