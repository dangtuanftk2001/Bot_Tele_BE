package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.account.service.AccountReservationService;
import com.botshop.bot.BotMessageSender;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.product.entity.Product;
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
class OrderServiceRefundTest {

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

    private OrderTable order(String status, String deliveryMode, String total) {
        return OrderTable.builder().id(1L).orderCode("ORD_A1B2C3D4").status(status).deliveryMode(deliveryMode)
                .totalAmount(new BigDecimal(total)).customerTelegramId(777L).build();
    }

    private void stubLocks(DeliveryOutbox outbox, OrderTable order) {
        when(deliveryOutboxRepository.findByOrderIdForUpdate(1L)).thenReturn(Optional.ofNullable(outbox));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));
    }

    @Test
    @DisplayName("AUTO + outbox FAILED có lần gửi uncertain: chặn hoàn tiền, không đụng ví/kho")
    void refund_whenDeliveryUncertain_shouldBeBlocked() {
        OrderTable order = order("DELIVERY_FAILED", "AUTO", "100000");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("FAILED").deliveryUncertain(true).build();
        stubLocks(outbox, order);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> orderService.refundPaidOrder(1L, "lỗi", "admin"));

        assertTrue(ex.getMessage().contains("CÓ THỂ đã nhận"));
        verifyNoInteractions(walletService, accountRepository, voucherService);
        assertEquals("DELIVERY_FAILED", order.getStatus());
        assertEquals("FAILED", outbox.getStatus());
    }

    @Test
    @DisplayName("AUTO + outbox FAILED chắc chắn chưa gửi: vẫn hoàn như cũ")
    void refund_whenAutoFailedCertain_shouldRefund() {
        OrderTable order = order("DELIVERY_FAILED", "AUTO", "100000");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("FAILED").build();
        stubLocks(outbox, order);
        when(orderRepository.save(any(OrderTable.class))).thenAnswer(inv -> inv.getArgument(0));

        orderService.refundPaidOrder(1L, "lỗi", "admin");

        verify(walletService).refundToWallet(eq(777L), eq(new BigDecimal("100000")), eq(order), eq("REFUND_ORDER_1"), anyString());
        assertEquals("REFUNDED", order.getStatus());
    }

    @Test
    @DisplayName("MANUAL đã chốt COMPLETED nhưng bot gửi thất bại hẳn: được hoàn, credential SOLD bị cách ly")
    void refund_whenManualCompletedButUndelivered_shouldRefundAndQuarantine() {
        OrderTable order = order("COMPLETED", "MANUAL", "100000");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("FAILED").build();
        stubLocks(outbox, order);
        OrderItem item = OrderItem.builder().id(7L).order(order).product(Product.builder().id(5L).build()).quantity(1).build();
        Account sold = Account.builder().id(3L).status("SOLD").build();
        when(orderItemRepository.findByOrderId(1L)).thenReturn(List.of(item));
        when(accountRepository.findByOrderItemIdForUpdate(7L)).thenReturn(List.of(sold));
        when(orderRepository.save(any(OrderTable.class))).thenAnswer(inv -> inv.getArgument(0));

        orderService.refundPaidOrder(1L, "khách chặn bot", "admin");

        assertEquals("QUARANTINED", sold.getStatus());
        verify(productRepository, never()).releaseManualStock(anyLong(), anyInt());
        verify(walletService).refundToWallet(eq(777L), eq(new BigDecimal("100000")), eq(order), anyString(), anyString());
        assertEquals("REFUNDED", order.getStatus());
        assertEquals("CANCELLED_REFUNDED", outbox.getStatus());
    }

    @Test
    @DisplayName("MANUAL COMPLETED đã gửi thành công (outbox SENT): vẫn cấm hoàn")
    void refund_whenManualCompletedAndSent_shouldBeRejected() {
        OrderTable order = order("COMPLETED", "MANUAL", "100000");
        stubLocks(DeliveryOutbox.builder().id(20L).orderId(1L).status("SENT").build(), order);

        assertThrows(IllegalStateException.class, () -> orderService.refundPaidOrder(1L, "x", "admin"));
        verifyNoInteractions(walletService);
    }

    @Test
    @DisplayName("MANUAL COMPLETED đã được đánh dấu giao ngoài bot (outbox MANUALLY_DELIVERED): cấm hoàn")
    void refund_whenManualCompletedMarkedDeliveredOutsideBot_shouldBeRejected() {
        OrderTable order = order("COMPLETED", "MANUAL", "100000");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("MANUALLY_DELIVERED").build();
        stubLocks(outbox, order);

        assertThrows(IllegalStateException.class, () -> orderService.refundPaidOrder(1L, "khách khiếu nại", "admin"));
        verify(walletService, never()).refundToWallet(anyLong(), any(), any(), anyString(), anyString());
        assertEquals("COMPLETED", order.getStatus());
        assertEquals("MANUALLY_DELIVERED", outbox.getStatus());
    }

    @Test
    @DisplayName("Uncertain + Admin chấp nhận rủi ro: vẫn hoàn NHƯNG phải cách ly credential và nhả voucher")
    void refund_whenAcceptCredentialLoss_shouldStillQuarantineAndReleaseVoucher() {
        OrderTable order = order("DELIVERY_FAILED", "AUTO", "100000");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("FAILED")
                .deliveryUncertain(true).deliveryUncertainReason("LOCK_EXPIRED_WHILE_PROCESSING").build();
        stubLocks(outbox, order);
        OrderItem item = OrderItem.builder().id(7L).order(order).product(Product.builder().id(5L).build()).quantity(1).build();
        Account sold = Account.builder().id(3L).status("SOLD").build();
        when(orderItemRepository.findByOrderId(1L)).thenReturn(List.of(item));
        when(accountRepository.findByOrderItemIdForUpdate(7L)).thenReturn(List.of(sold));
        when(voucherService.releaseUsageForOrder(1L)).thenReturn(1);
        when(orderRepository.save(any(OrderTable.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderTable refunded = orderService.refundPaidOrder(1L, "khách xác nhận chưa nhận", "admin", true);

        // Đây chính là thứ mà đường adminAdjust bỏ qua: credential phải bị cách ly, voucher phải được nhả
        assertEquals("QUARANTINED", sold.getStatus());
        verify(voucherService).releaseUsageForOrder(1L);
        verify(walletService).refundToWallet(eq(777L), eq(new BigDecimal("100000")), eq(order), anyString(), anyString());
        assertEquals("REFUNDED", refunded.getStatus());
        assertTrue(refunded.getAdminNote().contains("CHẤP NHẬN RỦI RO"));
    }

    @Test
    @DisplayName("Uncertain + chấp nhận rủi ro nhưng không nhập lý do: từ chối để giữ dấu vết audit")
    void refund_whenAcceptCredentialLossWithoutReason_shouldBeRejected() {
        OrderTable order = order("DELIVERY_FAILED", "AUTO", "100000");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("FAILED")
                .deliveryUncertain(true).build();
        stubLocks(outbox, order);

        assertThrows(IllegalStateException.class, () -> orderService.refundPaidOrder(1L, "   ", "admin", true));
        verifyNoInteractions(walletService, accountRepository, voucherService);
        assertEquals("DELIVERY_FAILED", order.getStatus());
    }

    @Test
    @DisplayName("Đơn KHÔNG uncertain: cờ chấp nhận rủi ro không đổi hành vi, không ghi ghi chú thừa")
    void refund_whenNotUncertain_acceptFlagShouldBeNoOp() {
        OrderTable order = order("DELIVERY_FAILED", "AUTO", "100000");
        stubLocks(DeliveryOutbox.builder().id(20L).orderId(1L).status("FAILED").build(), order);
        when(orderRepository.save(any(OrderTable.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderTable refunded = orderService.refundPaidOrder(1L, "lỗi", "admin", true);

        assertEquals("REFUNDED", refunded.getStatus());
        assertFalse(refunded.getAdminNote().contains("CHẤP NHẬN RỦI RO"));
    }

    @Test
    @DisplayName("Đơn 0đ (voucher miễn phí): không gọi ví, vẫn hoàn lượt voucher và chuyển REFUNDED")
    void refund_whenZeroAmountOrder_shouldSkipWalletButReleaseVoucher() {
        OrderTable order = order("PAID_MANUAL_PENDING", "MANUAL", "0");
        stubLocks(null, order);
        when(orderRepository.save(any(OrderTable.class))).thenAnswer(inv -> inv.getArgument(0));
        when(voucherService.releaseUsageForOrder(1L)).thenReturn(1);

        OrderTable refunded = orderService.refundPaidOrder(1L, "lỗi shop", "admin");

        verify(walletService, never()).refundToWallet(any(), any(), any(), any(), any());
        verify(voucherService).releaseUsageForOrder(1L);
        assertEquals("REFUNDED", refunded.getStatus());
    }
}
