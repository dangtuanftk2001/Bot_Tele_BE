package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.account.service.AccountReservationService;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.dto.manual.CompleteManualDeliveryRequest;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.enums.DeliverySource;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.product.entity.Product;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DeliveryOutboxTxServiceManualDeliveryTest {

    @Mock private DeliveryOutboxRepository outboxRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private AccountRepository accountRepository;
    @Mock private AccountReservationService accountReservationService;
    @Mock private NotificationService notificationService;

    private DeliveryOutboxTxService service;
    private OrderTable order;
    private OrderItem item;

    @BeforeEach
    void setUp() {
        service = new DeliveryOutboxTxService(outboxRepository, orderRepository, orderItemRepository,
                accountRepository, accountReservationService, notificationService, new DeliveryContentBuilder());

        order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PAID_MANUAL_PENDING")
                .deliveryMode("MANUAL")
                .customerTelegramId(999L)
                .build();
        Product product = Product.builder().id(5L).name("Canva Pro").accountFormat("Email|Mật khẩu").displayType("MULTI_LINE").build();
        item = OrderItem.builder().id(7L).order(order).product(product).quantity(1).build();
    }

    private void stubOrder() {
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderIdOrderByIdAscForUpdate(1L)).thenReturn(List.of(item));
    }

    @Test
    @DisplayName("INVENTORY: chốt đơn -> COMPLETED + tạo Outbox PENDING có mật khẩu đã escape")
    void completeManual_inventory_shouldEnqueueOutbox() {
        stubOrder();
        Account acc = Account.builder().id(3L).status("RESERVED").accountData(List.of("a@b.com", "P<1>&")).build();
        when(accountRepository.findByOrderItemIdAndStatusForUpdate(7L, "RESERVED")).thenReturn(List.of(acc));

        service.completeManualDelivery(1L, new CompleteManualDeliveryRequest(DeliverySource.INVENTORY, null, false, null), "admin");

        assertEquals("COMPLETED", order.getStatus());
        assertEquals("SOLD", acc.getStatus());
        ArgumentCaptor<DeliveryOutbox> captor = ArgumentCaptor.forClass(DeliveryOutbox.class);
        verify(outboxRepository).save(captor.capture());
        DeliveryOutbox outbox = captor.getValue();
        assertEquals("PENDING", outbox.getStatus());
        assertEquals(999L, outbox.getCustomerTelegramId());
        assertTrue(outbox.getCredentialContent().contains("P&lt;1&gt;&amp;"));
        assertTrue(outbox.getCredentialContent().contains("ORD_A1B2C3D4"));
    }

    @Test
    @DisplayName("CUSTOM: nội dung Admin nhập được escape và đưa vào Outbox")
    void completeManual_custom_shouldEnqueueEscapedContent() {
        stubOrder();

        service.completeManualDelivery(1L, new CompleteManualDeliveryRequest(DeliverySource.CUSTOM, "Link <b>mời</b> & code", false, true), "admin");

        ArgumentCaptor<DeliveryOutbox> captor = ArgumentCaptor.forClass(DeliveryOutbox.class);
        verify(outboxRepository).save(captor.capture());
        assertTrue(captor.getValue().getCredentialContent().contains("<pre>Link &lt;b&gt;mời&lt;/b&gt; &amp; code</pre>"));
    }

    @Test
    @DisplayName("notifyCustomer=false: không tạo Outbox")
    void completeManual_notifyFalse_shouldNotEnqueue() {
        stubOrder();

        service.completeManualDelivery(1L, new CompleteManualDeliveryRequest(DeliverySource.CUSTOM, "Đã giao qua chat", false, false), "admin");

        assertEquals("COMPLETED", order.getStatus());
        verify(outboxRepository, never()).save(any());
    }

    @Test
    @DisplayName("Không có Telegram ID: không tạo Outbox, bắn notification cho Admin")
    void completeManual_noTelegramId_shouldNotifyAdmin() {
        order.setCustomerTelegramId(null);
        stubOrder();

        service.completeManualDelivery(1L, new CompleteManualDeliveryRequest(DeliverySource.CUSTOM, "abc", false, null), "admin");

        verify(outboxRepository, never()).save(any());
        verify(notificationService).createNotification(eq("Không thể gửi hàng qua bot"), contains("ORD_A1B2C3D4"), eq("DELIVERY_FAILED"), eq("ORD_A1B2C3D4"));
    }

    @Test
    @DisplayName("Worker gửi thành công cho đơn MANUAL đã COMPLETED: Outbox SENT, không bị đánh dấu REVIEW")
    void completeDelivery_manualCompleted_shouldMarkSent() {
        order.setStatus("COMPLETED");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("PROCESSING").lockToken("t").build();
        when(outboxRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(outbox));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        service.completeDelivery(20L, "t", true, 55L, null);

        assertEquals("SENT", outbox.getStatus());
        assertEquals("COMPLETED", order.getStatus());
    }

    @Test
    @DisplayName("Worker thất bại 5 lần cho đơn MANUAL: đơn vẫn COMPLETED, Outbox FAILED, báo Admin")
    void completeDelivery_manualFailedFiveTimes_shouldKeepCompleted() {
        order.setStatus("COMPLETED");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("PROCESSING").lockToken("t").retryCount(4).build();
        when(outboxRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(outbox));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        service.completeDelivery(20L, "t", false, null, "blocked");

        assertEquals("FAILED", outbox.getStatus());
        assertEquals("COMPLETED", order.getStatus());
        verify(notificationService).createNotification(anyString(), contains("ORD_A1B2C3D4"), eq("DELIVERY_FAILED"), eq("ORD_A1B2C3D4"));
    }

    @Test
    @DisplayName("Lỗi uncertain (timeout): bật cờ deliveryUncertain, vẫn retry")
    void completeDelivery_uncertainFailure_shouldFlagOutboxAndRetry() {
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("PROCESSING").lockToken("t").retryCount(0).build();
        when(outboxRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(outbox));

        service.completeDelivery(20L, "t", false, null, "Read timed out", true);

        assertTrue(outbox.getDeliveryUncertain());
        assertEquals("PENDING", outbox.getStatus());
    }

    @Test
    @DisplayName("Lỗi chắc chắn (403) không bật cờ; cờ đã bật từ trước thì không bị tắt")
    void completeDelivery_certainFailure_shouldNotClearOrSetFlag() {
        DeliveryOutbox fresh = DeliveryOutbox.builder().id(20L).orderId(1L).status("PROCESSING").lockToken("t").retryCount(0).build();
        DeliveryOutbox flagged = DeliveryOutbox.builder().id(21L).orderId(1L).status("PROCESSING").lockToken("t")
                .retryCount(0).deliveryUncertain(true).build();
        when(outboxRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(fresh));
        when(outboxRepository.findByIdForUpdate(21L)).thenReturn(Optional.of(flagged));

        service.completeDelivery(20L, "t", false, null, "blocked", false);
        service.completeDelivery(21L, "t", false, null, "blocked", false);

        assertFalse(fresh.getDeliveryUncertain());
        assertTrue(flagged.getDeliveryUncertain());
    }

    @Test
    @DisplayName("Gửi lại Outbox FAILED của đơn MANUAL: reset PENDING, giữ đơn COMPLETED")
    void retryDelivery_manualCompleted_shouldResetOutboxOnly() {
        order.setStatus("COMPLETED");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("FAILED").retryCount(5).build();
        when(outboxRepository.findByOrderIdForUpdate(1L)).thenReturn(Optional.of(outbox));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        service.retryDelivery(1L);

        assertEquals("PENDING", outbox.getStatus());
        assertEquals(0, outbox.getRetryCount());
        assertEquals("COMPLETED", order.getStatus());
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("Gửi một phần (có messageId dù thất bại): PARTIAL_SENT_REVIEW_REQUIRED, đơn DELIVERY_REVIEW_REQUIRED, không retry")
    void completeDelivery_partialSend_shouldNotRetryNorFail() {
        order.setStatus("DELIVERY_PENDING");
        order.setDeliveryMode("AUTO");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("PROCESSING").lockToken("t").retryCount(0).build();
        when(outboxRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(outbox));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        service.completeDelivery(20L, "t", false, 555L, "Telegram send error: timeout");

        assertEquals("PARTIAL_SENT_REVIEW_REQUIRED", outbox.getStatus());
        assertEquals(555L, outbox.getTelegramMessageId());
        assertEquals(0, outbox.getRetryCount());
        assertNull(outbox.getLockToken());
        assertEquals("DELIVERY_REVIEW_REQUIRED", order.getStatus());
        verify(notificationService).createNotification(eq("Giao hàng một phần"), contains("KHÔNG hoàn tiền"), eq("DELIVERY_FAILED"), eq("ORD_A1B2C3D4"));
    }

    @Test
    @DisplayName("Đơn AUTO gửi một phần: Admin đánh dấu đã giao tay được")
    void markManuallyDelivered_partialSend_shouldComplete() {
        order.setStatus("DELIVERY_REVIEW_REQUIRED");
        order.setDeliveryMode("AUTO");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("PARTIAL_SENT_REVIEW_REQUIRED").build();
        when(outboxRepository.findByOrderIdForUpdate(1L)).thenReturn(Optional.of(outbox));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        service.markManuallyDelivered(1L, "Đã gửi bù qua chat", "admin");

        assertEquals("MANUALLY_DELIVERED", outbox.getStatus());
        assertEquals("COMPLETED", order.getStatus());
    }

    @Test
    @DisplayName("Đơn MANUAL đã chốt, bot gửi thất bại, Admin tự giao ngoài bot: đóng outbox, giữ nguồn giao và người chốt")
    void markManuallyDelivered_manualCompletedFailed_shouldCloseOutboxAndKeepSource() {
        order.setStatus("COMPLETED");
        order.setDeliverySource(DeliverySource.CUSTOM);
        order.setManuallyDeliveredBy("staff1");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("FAILED").lockToken("t").build();
        when(outboxRepository.findByOrderIdForUpdate(1L)).thenReturn(Optional.of(outbox));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        service.markManuallyDelivered(1L, "Đã gửi qua chat riêng", "admin");

        assertEquals("MANUALLY_DELIVERED", outbox.getStatus());
        assertNull(outbox.getLockToken());
        assertEquals("COMPLETED", order.getStatus());
        assertEquals(DeliverySource.CUSTOM, order.getDeliverySource());
        assertEquals("staff1", order.getManuallyDeliveredBy());
        assertTrue(order.getAdminNote().contains("[GIAO NGOÀI BOT] admin"));
        assertTrue(order.getAdminNote().contains("Đã gửi qua chat riêng"));
    }

    @Test
    @DisplayName("Đơn MANUAL đã chốt nhưng bot đã gửi thành công: không cho đánh dấu giao ngoài bot")
    void markManuallyDelivered_manualCompletedNotFailed_shouldReject() {
        order.setStatus("COMPLETED");
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("SENT").build();
        when(outboxRepository.findByOrderIdForUpdate(1L)).thenReturn(Optional.of(outbox));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.markManuallyDelivered(1L, null, "admin"));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("SENT", outbox.getStatus());
    }

    @Test
    @DisplayName("Đơn MANUAL chưa chốt: phải giao qua panel, không được đánh dấu giao ngoài bot")
    void markManuallyDelivered_manualPending_shouldReject() {
        DeliveryOutbox outbox = DeliveryOutbox.builder().id(20L).orderId(1L).status("FAILED").build();
        when(outboxRepository.findByOrderIdForUpdate(1L)).thenReturn(Optional.of(outbox));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.markManuallyDelivered(1L, null, "admin"));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("FAILED", outbox.getStatus());
        assertEquals("PAID_MANUAL_PENDING", order.getStatus());
    }
}
