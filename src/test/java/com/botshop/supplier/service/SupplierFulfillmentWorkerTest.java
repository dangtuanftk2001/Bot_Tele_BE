package com.botshop.supplier.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SupplierFulfillmentWorkerTest {

    @Mock private SupplierFulfillmentTxService txService;
    @Mock private SupplierConfigRepository supplierConfigRepository;
    @Mock private SupplierApiClient apiClient;
    @Mock private SupplierSyncService supplierSyncService;
    @Mock private BotMessageSender messageSender;

    private SupplierFulfillmentWorker worker;

    @BeforeEach
    void setUp() {
        worker = new SupplierFulfillmentWorker(
                txService,
                supplierConfigRepository,
                apiClient,
                new SupplierPricingService(),
                supplierSyncService,
                messageSender
        );
    }

    @Test
    void whenSupplierPriceIncreased_blocksBuy_autoRefundsAndNotifiesCustomerAndAdmin() {
        SupplierConfig supplier = SupplierConfig.builder()
                .id(1L)
                .isActive(true)
                .priceIncreaseGuard("BLOCK_ON_ANY_INCREASE")
                .build();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                10L, 100L, "ORD_TEST1234", 1L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("20000"), new BigDecimal("25000"), null, 0,
                50L, 5L, 69L, 1, null, null, 99999L
        );

        SupplierApiDtos.RemoteProduct remote = new SupplierApiDtos.RemoteProduct();
        remote.setId(69L);
        remote.setName("Claude API");
        remote.setStock(50);
        remote.setPriceVnd(new BigDecimal("26000")); // tăng giá!

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(supplierConfigRepository.findById(1L)).thenReturn(Optional.of(supplier));
        when(supplierSyncService.fetchRemoteProduct(supplier, 69L, true)).thenReturn(remote);
        when(txService.autoRefundOnSupplierFailure(eq(job), anyString(), anyString(), isNull(), eq(remote)))
                .thenReturn(new SupplierFulfillmentTxService.RefundOutcome(
                        true, 99999L, "ORD_TEST1234", new BigDecimal("25000"),
                        new BigDecimal("25000"), false, null, "Giá thay đổi", "Admin alert"));
        when(messageSender.resolveSupportTelegramDisplay()).thenReturn("@my_tele_admin");
        var contactKb = new org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup();
        when(messageSender.buildAdminContactKeyboard()).thenReturn(contactKb);

        worker.processFulfillmentOutbox();

        // Tuyệt đối KHÔNG gọi POST /api/buy khi giá đã tăng
        verify(apiClient, never()).buyProductVnd(any(), any(), anyInt());
        verify(txService).autoRefundOnSupplierFailure(
                eq(job),
                eq(SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON),
                contains("vừa tăng"),
                isNull(),
                eq(remote));
        verify(messageSender).sendMessageWithMarkup(eq(99999L), argThat(msg ->
                msg.contains("HOÀN TIỀN VÀO VÍ")
                        && msg.contains("• *Lý do:* Hệ thống bị lỗi, hãy liên hệ tele admin (@my_tele_admin)")
                        && !msg.contains("Giá thay đổi")), eq(contactKb));
        verify(supplierSyncService).sendAdminTelegramAlert(contains("Admin alert"));
    }

    @Test
    void whenSupplierBuySucceeds_completesProductFulfillmentWithAllItems() {
        SupplierConfig supplier = SupplierConfig.builder()
                .id(1L)
                .isActive(true)
                .priceIncreaseGuard("BLOCK_ON_ANY_INCREASE")
                .build();

        SupplierFulfillmentTxService.ClaimedJob job = new SupplierFulfillmentTxService.ClaimedJob(
                11L, 101L, "ORD_OK123456", 1L, "BUY_PRODUCT", "PENDING", "tok",
                new BigDecimal("100"), new BigDecimal("1000"), null, 0,
                51L, 6L, 60L, 1, null, null, 88888L
        );

        SupplierApiDtos.RemoteProduct remote = new SupplierApiDtos.RemoteProduct();
        remote.setId(60L);
        remote.setName("API TEST");
        remote.setStock(118);
        remote.setPriceVnd(new BigDecimal("100"));

        SupplierApiDtos.BuyOrderInfo orderInfo = new SupplierApiDtos.BuyOrderInfo();
        orderInfo.setOrderGroup("ORD17000001");
        orderInfo.setQuantity(1);
        orderInfo.setBonus(1);
        orderInfo.setTotalItems(2);
        orderInfo.setTotalPrice(new BigDecimal("100"));

        SupplierApiDtos.BuyResponse buyBody = new SupplierApiDtos.BuyResponse();
        buyBody.setSuccess(true);
        buyBody.setOrder(orderInfo);
        buyBody.setItems(List.of("acc1|pass1", "bonus_acc|bonus_pass"));
        buyBody.setNewBalance(new BigDecimal("304"));

        when(txService.claimBatch(anyString())).thenReturn(List.of(job));
        when(supplierConfigRepository.findById(1L)).thenReturn(Optional.of(supplier));
        when(supplierSyncService.fetchRemoteProduct(supplier, 60L, true)).thenReturn(remote);
        when(apiClient.buyProductVnd(supplier, 60L, 1))
                .thenReturn(new SupplierApiClient.HttpCallResult<>(200, buyBody, "{}", null, false));

        worker.processFulfillmentOutbox();

        verify(txService).completeProductFulfillment(eq(job), eq(buyBody), eq("{}"));
        verify(txService, never()).autoRefundOnSupplierFailure(any(), any(), any(), any(), any());
    }
}
