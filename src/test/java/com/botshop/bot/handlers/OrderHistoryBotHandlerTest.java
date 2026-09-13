package com.botshop.bot.handlers;

import com.botshop.account.repository.AccountRepository;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.DeliveryContentBuilder;
import com.botshop.order.service.TelegramDeliverySender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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
class OrderHistoryBotHandlerTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private AccountRepository accountRepository;
    @Mock private DeliveryOutboxRepository outboxRepository;
    @Mock private TelegramDeliverySender deliverySender;

    private OrderHistoryBotHandler handler;

    @BeforeEach
    void setUp() {
        handler = new OrderHistoryBotHandler(orderRepository, orderItemRepository, accountRepository,
                outboxRepository, new DeliveryContentBuilder(), deliverySender);
        lenient().when(deliverySender.sendHtml(anyLong(), anyString()))
                .thenReturn(new TelegramDeliverySender.Result(true, 1L, null));
    }

    private OrderTable order(String status, Long ownerTelegramId) {
        return OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status(status)
                .deliveryMode("AUTO")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(ownerTelegramId)
                .build();
    }

    @Test
    @DisplayName("Chống IDOR: người khác xem đơn -> 'Không tìm thấy', không lộ credential")
    void sendOrderDetail_otherUser_shouldNotRevealOrder() {
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order("COMPLETED", 111L)));

        handler.sendOrderDetail(222L, 222L, 1L);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(deliverySender).sendHtml(eq(222L), captor.capture());
        assertTrue(captor.getValue().contains("Không tìm thấy đơn hàng"));
        assertFalse(captor.getValue().contains("ORD_A1B2C3D4"));
        verifyNoInteractions(outboxRepository, orderItemRepository);
    }

    @Test
    @DisplayName("Chat khác chat riêng của chủ đơn (group): không gửi gì, không truy vấn đơn")
    void sendOrderDetail_chatIsNotUserPrivateChat_shouldDoNothing() {
        handler.sendOrderDetail(-100200300L, 111L, 1L);
        handler.sendOrderList(null, -100200300L, 111L, 0, null);

        verifyNoInteractions(orderRepository, deliverySender);
    }

    @Test
    @DisplayName("Chủ đơn COMPLETED: xem lại được nội dung bàn giao từ Outbox")
    void sendOrderDetail_owner_shouldShowDeliveryContent() {
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order("COMPLETED", 111L)));
        when(orderItemRepository.findByOrderIdOrderByIdAsc(1L)).thenReturn(List.of());
        when(outboxRepository.findByOrderId(1L)).thenReturn(Optional.of(
                DeliveryOutbox.builder().orderId(1L).credentialContent("<code>secret&amp;1</code>").build()));

        handler.sendOrderDetail(111L, 111L, 1L);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(deliverySender).sendHtml(eq(111L), captor.capture());
        assertTrue(captor.getValue().contains("<code>secret&amp;1</code>"));
    }

    @Test
    @DisplayName("Đơn REFUNDED: không bao giờ hiển thị credential")
    void sendOrderDetail_refunded_shouldNotShowCredentials() {
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order("REFUNDED", 111L)));
        when(orderItemRepository.findByOrderIdOrderByIdAsc(1L)).thenReturn(List.of());

        handler.sendOrderDetail(111L, 111L, 1L);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(deliverySender).sendHtml(eq(111L), captor.capture());
        assertFalse(captor.getValue().contains("THÔNG TIN BÀN GIAO"));
        verifyNoInteractions(outboxRepository, accountRepository);
    }
}
