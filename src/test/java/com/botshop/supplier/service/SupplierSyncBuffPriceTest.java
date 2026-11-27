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

    @InjectMocks
    private SupplierSyncService syncService;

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
}
