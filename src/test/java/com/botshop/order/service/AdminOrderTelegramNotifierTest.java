package com.botshop.order.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.product.entity.Product;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminOrderTelegramNotifierTest {

    @Mock
    private BotConfig botConfig;
    @Mock
    private BotMessageSender messageSender;
    @Mock
    private OrderItemRepository orderItemRepository;
    @Mock
    private SupplierConfigRepository supplierConfigRepository;

    @InjectMocks
    private AdminOrderTelegramNotifier notifier;

    @Test
    @DisplayName("Đơn Dropship API hoàn tất gửi đủ mã nguồn, khách trả, vốn nguồn, lãi ròng và ví nguồn còn lại")
    void notifyOrderCompleted_externalApiIncludesProfitAndSupplierBalance() {
        when(botConfig.getAdminChatId()).thenReturn(999888L);

        Product product = Product.builder().id(10L).name("Muse AI *Pro*").supplierId(1L).build();
        OrderItem item = new OrderItem();
        item.setProduct(product);
        item.setQuantity(2);

        OrderTable order = new OrderTable();
        order.setId(50L);
        order.setOrderCode("ORD_TEST01");
        order.setDeliveryMode("EXTERNAL_API");
        order.setOrderType("STANDARD");
        order.setExternalOrderRef("ORD17000001");
        order.setCustomerUsername("khach_vip");
        order.setCustomerFullName("Tuấn");
        order.setCustomerTelegramId(123456L);
        order.setPaymentMethod("BANK_TRANSFER");
        order.setTotalAmount(new BigDecimal("120000"));
        order.setSupplierCostTotal(new BigDecimal("80000"));

        SupplierConfig supplier = SupplierConfig.builder()
                .id(1L)
                .lastBalanceVnd(new BigDecimal("420000"))
                .build();

        when(orderItemRepository.findByOrderIdOrderByIdAsc(50L)).thenReturn(List.of(item));
        when(supplierConfigRepository.findById(1L)).thenReturn(Optional.of(supplier));

        notifier.notifyOrderCompletedAfterCommit(order);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(messageSender).sendMessageToUser(eq(999888L), captor.capture());
        String text = captor.getValue();

        assertTrue(text.contains("ĐƠN DROPSHIP API HOÀN TẤT"));
        assertTrue(text.contains("ORD_TEST01"));
        assertTrue(text.contains("ORD17000001"));
        assertTrue(text.contains("Muse AI Pro × *2*"));
        assertTrue(text.contains("120,000đ"));
        assertTrue(text.contains("80,000đ"));
        assertTrue(text.contains("+40,000đ"));
        assertTrue(text.contains("420,000đ"));
    }

    @Test
    @DisplayName("Đơn Buff Token Muse AI hoàn tất gửi tổng B, mã mời, batch_id, lãi ròng")
    void notifyOrderCompleted_buffTokenIncludesBillionsAndBatchId() {
        when(botConfig.getAdminChatId()).thenReturn(999888L);

        OrderTable order = new OrderTable();
        order.setId(51L);
        order.setOrderCode("ORD_BUFF01");
        order.setDeliveryMode("EXTERNAL_API");
        order.setOrderType("BUFF_TOKEN");
        order.setExternalOrderRef("BUFF17700001");
        order.setBuffTotalBillions(20);
        order.setBuffOrdersText("ABBADJ 20");
        order.setCustomerTelegramId(777888L);
        order.setPaymentMethod("WALLET");
        order.setTotalAmount(new BigDecimal("130000"));
        order.setSupplierCostTotal(new BigDecimal("30000"));

        when(orderItemRepository.findByOrderIdOrderByIdAsc(51L)).thenReturn(List.of());
        when(supplierConfigRepository.findFirstByIsActiveTrueOrderByIdAsc())
                .thenReturn(Optional.of(SupplierConfig.builder().lastBalanceVnd(new BigDecimal("470000")).build()));

        notifier.notifyOrderCompletedAfterCommit(order);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(messageSender).sendMessageToUser(eq(999888L), captor.capture());
        String text = captor.getValue();

        assertTrue(text.contains("ĐƠN BUFF TOKEN MUSE AI HOÀN TẤT"));
        assertTrue(text.contains("BUFF17700001"));
        assertTrue(text.contains("*20B* token"));
        assertTrue(text.contains("ABBADJ 20"));
        assertTrue(text.contains("130,000đ"));
        assertTrue(text.contains("30,000đ"));
        assertTrue(text.contains("+100,000đ"));
        assertTrue(text.contains("470,000đ"));
    }

    @Test
    @DisplayName("Đơn kho tự động (AUTO) hoàn tất gửi thông báo về Telegram Admin")
    void notifyOrderCompleted_autoOrderSendsTelegramToAdmin() {
        when(botConfig.getAdminChatId()).thenReturn(999888L);

        Product product = Product.builder().id(1L).name("ChatGPT Plus").build();
        OrderItem item = new OrderItem();
        item.setProduct(product);
        item.setQuantity(1);

        OrderTable order = new OrderTable();
        order.setId(52L);
        order.setOrderCode("ORD_AUTO01");
        order.setDeliveryMode("AUTO");
        order.setCustomerFullName("Minh");
        order.setCustomerTelegramId(555L);
        order.setPaymentMethod("FREE_VOUCHER");
        order.setVoucherCode("VIP100");
        order.setDiscountAmount(new BigDecimal("150000"));
        order.setTotalAmount(BigDecimal.ZERO);

        when(orderItemRepository.findByOrderIdOrderByIdAsc(52L)).thenReturn(List.of(item));

        notifier.notifyOrderCompletedAfterCommit(order);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(messageSender).sendMessageToUser(eq(999888L), captor.capture());
        String text = captor.getValue();

        assertTrue(text.contains("ĐƠN HÀNG TỰ ĐỘNG HOÀN TẤT"));
        assertTrue(text.contains("ORD_AUTO01"));
        assertTrue(text.contains("ChatGPT Plus × *1*"));
        assertTrue(text.contains("VIP100"));
    }

    @Test
    @DisplayName("Đơn thủ công (MANUAL) vừa thanh toán nhắn ngay cho Admin để vào giao hàng")
    void notifyManualOrderPaid_sendsImmediateAlert() {
        when(botConfig.getAdminChatId()).thenReturn(999888L);

        Product product = Product.builder().id(2L).name("Nâng cấp chính chủ").build();
        OrderItem item = new OrderItem();
        item.setProduct(product);
        item.setQuantity(1);

        OrderTable order = new OrderTable();
        order.setId(53L);
        order.setOrderCode("ORD_MAN01");
        order.setDeliveryMode("MANUAL");
        order.setCustomerTelegramId(333L);
        order.setPaymentMethod("BANK_TRANSFER");
        order.setTotalAmount(new BigDecimal("200000"));

        notifier.notifyManualOrderPaidAfterCommit(order, List.of(item));

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(messageSender).sendMessageToUser(eq(999888L), captor.capture());
        String text = captor.getValue();

        assertTrue(text.contains("ĐƠN THỦ CÔNG MỚI CẦN GIAO"));
        assertTrue(text.contains("ORD_MAN01"));
        assertTrue(text.contains("Nâng cấp chính chủ × *1*"));
        assertTrue(text.contains("200,000đ"));
    }

    @Test
    @DisplayName("Chưa cấu hình Admin Chat ID -> bỏ qua an toàn, không gọi Telegram")
    void notifyOrderCompleted_skipsWhenAdminChatIdMissing() {
        when(botConfig.getAdminChatId()).thenReturn(null);

        OrderTable order = new OrderTable();
        order.setOrderCode("ORD_SKIP");

        notifier.notifyOrderCompletedAfterCommit(order);

        verifyNoInteractions(messageSender, orderItemRepository, supplierConfigRepository);
    }
}
