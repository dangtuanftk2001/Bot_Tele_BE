package com.botshop.order.service;

import com.botshop.account.repository.AccountRepository;
import com.botshop.account.service.AccountReservationService;
import com.botshop.bot.BotMessageSender;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.product.repository.ProductRepository;
import com.botshop.voucher.service.VoucherService;
import com.botshop.wallet.service.WalletService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceManualConfirmTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private AccountRepository accountRepository;
    @Mock private ProductRepository productRepository;
    @Mock private DeliveryOutboxRepository deliveryOutboxRepository;
    @Mock private WalletService walletService;
    @Mock private NotificationService notificationService;
    @Mock private BotMessageSender messageSender;
    @Mock private AccountReservationService accountReservationService;
    @Mock private TelegramCustomerRepository customerRepository;
    @Mock private VoucherService voucherService;
    @Mock private DeliveryContentBuilder deliveryContentBuilder;
    @Mock private StepUpAuthService stepUpAuthService;

    @InjectMocks
    private OrderService orderService;

    private OrderTable pendingManualOrder() {
        return OrderTable.builder().id(1L).orderCode("ORD_A1B2C3D4").status("PENDING")
                .paymentMethod("BANK_TRANSFER").deliveryMode("MANUAL")
                .totalAmount(new BigDecimal("100000")).build();
    }

    @Test
    @DisplayName("Duyệt tay: set cờ + mã GD chuẩn hóa, ghi vào note/audit")
    void confirmManually_shouldFlagOrderAndStoreNormalizedRef() {
        OrderTable order = pendingManualOrder();
        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(orderRepository.existsByManualPaymentRef("FT2609150001")).thenReturn(false);
        when(orderItemRepository.findByOrderId(1L)).thenReturn(List.of());

        OrderService.ConfirmPaymentResult result = orderService.confirmPaymentManually(
                "ORD_A1B2C3D4", "khách ghi sai nội dung", "  ft2609150001 ", "admin");

        assertEquals(OrderService.ConfirmPaymentResult.MANUAL_PENDING, result);
        assertTrue(order.getPaymentConfirmedManually());
        assertEquals("FT2609150001", order.getManualPaymentRef());
        assertTrue(order.getAdminNote().contains("FT2609150001"));
        verify(stepUpAuthService).audit(eq("admin"), eq("CONFIRM_ORDER_PAYMENT"), eq("ORD_A1B2C3D4"), contains("FT2609150001"));
    }

    @Test
    @DisplayName("Mã GD đã dùng cho đơn khác: chặn, không xác nhận thanh toán")
    void confirmManually_reusedRef_shouldBeRejected() {
        OrderTable order = pendingManualOrder();
        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(orderRepository.existsByManualPaymentRef("FT2609150001")).thenReturn(true);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                orderService.confirmPaymentManually("ORD_A1B2C3D4", "lý do", "FT2609150001", "admin"));

        assertTrue(ex.getMessage().contains("FT2609150001"));
        assertEquals("PENDING", order.getStatus());
        assertNotEquals(Boolean.TRUE, order.getPaymentConfirmedManually());
        verify(orderItemRepository, never()).findByOrderId(anyLong());
    }

    @Test
    @DisplayName("Thiếu mã GD: chặn trước khi lock đơn")
    void confirmManually_blankRef_shouldBeRejected() {
        assertThrows(BusinessException.class, () ->
                orderService.confirmPaymentManually("ORD_A1B2C3D4", "lý do", "   ", "admin"));
        verifyNoInteractions(orderRepository);
    }
}
