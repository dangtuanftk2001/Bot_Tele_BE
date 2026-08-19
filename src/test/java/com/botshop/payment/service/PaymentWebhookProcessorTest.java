package com.botshop.payment.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotShopTelegramBot;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.order.service.OrderService;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.repository.WalletTransactionRepository;
import com.botshop.wallet.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentWebhookProcessorTest {

    @Mock
    private PaymentWebhookEventRepository webhookEventRepository;
    @Mock
    private WalletService walletService;
    @Mock
    private WalletTransactionRepository walletTransactionRepository;
    @Mock
    private OrderService orderService;
    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderCancellationService cancellationService;
    @Mock
    private BotMessageSender messageSender;
    @Mock
    private BotShopTelegramBot bot;
    @Mock
    private NotificationService notificationService;

    @InjectMocks
    private PaymentWebhookProcessor processor;

    @BeforeEach
    void setUp() {
        when(webhookEventRepository.saveAndFlush(any(PaymentWebhookEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(webhookEventRepository.save(any(PaymentWebhookEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    @DisplayName("1. Thiếu tiền: Hủy đơn, hoàn ví, nối note và bắn notification cảnh báo")
    void underpaid_shouldCancelOrderRefundWalletAppendNoteAndNotify() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PENDING")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(123456L)
                .customerUsername("testuser")
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(walletService.deposit(eq(123456L), eq(new BigDecimal("40000")), eq("ORD_A1B2C3D4_UNDERPAID"), anyString()))
                .thenReturn(WalletTransaction.builder().balanceAfter(new BigDecimal("40000")).build());

        PaymentWebhookFacade.WebhookResult result = processor.processWebhookInTransaction(
                new BigDecimal("40000"), "Chuyen tien ORD_A1B2C3D4", "TX_1001"
        );

        assertEquals(PaymentWebhookFacade.WebhookResult.SUCCESS, result);
        assertEquals("CANCELLED_UNDERPAID", order.getStatus());
        assertNotNull(order.getAdminNote());
        assertTrue(order.getAdminNote().startsWith("[THANH TOÁN TỰ ĐỘNG]"));
        assertTrue(order.getAdminNote().contains("Khách thanh toán thiếu: Đơn hàng 100,000đ nhưng chỉ chuyển 40,000đ (Thiếu 60,000đ)"));
        assertTrue(order.getAdminNote().contains("SEPAY_UNDERPAID_TX_1001"));

        verify(orderRepository).save(order);
        verify(cancellationService).releaseOnlyReservedAccounts(order);
        verify(notificationService).createNotification(
                eq("Đơn hàng thiếu tiền"),
                contains("ORD_A1B2C3D4"),
                eq("ORDER"),
                eq("ORD_A1B2C3D4")
        );
    }

    @Test
    @DisplayName("2. Thiếu tiền: Bảo toàn ghi chú cũ của Admin trước khi nối thêm note tự động")
    void underpaid_shouldNotOverwriteExistingAdminNote() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PENDING")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(123456L)
                .adminNote("Ghi chú của Admin từ trước")
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));

        processor.processWebhookInTransaction(new BigDecimal("50000"), "ORD_A1B2C3D4", "TX_1002");

        assertNotNull(order.getAdminNote());
        assertTrue(order.getAdminNote().startsWith("Ghi chú của Admin từ trước\n\n[THANH TOÁN TỰ ĐỘNG]"));
    }

    @Test
    @DisplayName("3. Chuyển thừa khi thanh toán thành công: Ghi nhận thanh toán và cộng phần thừa vào ví")
    void overpaid_whenPaymentApplied_shouldCreditSurplusAndDescribeAccurately() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PENDING")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(123456L)
                .customerUsername("buyer")
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(orderService.confirmPayment("ORD_A1B2C3D4")).thenReturn(OrderService.ConfirmPaymentResult.DELIVERY_PENDING);

        processor.processWebhookInTransaction(new BigDecimal("150000"), "ORD_A1B2C3D4", "TX_1003");

        verify(walletService).deposit(eq(123456L), eq(new BigDecimal("50000")), eq("ORD_A1B2C3D4_SURPLUS"), eq("SEPAY_SURPLUS_TX_1003"));
        assertTrue(order.getAdminNote().contains("Khách chuyển thừa 50,000đ (Đơn 100,000đ, chuyển 150,000đ). Thanh toán đơn đã được ghi nhận"));
        verify(orderRepository).save(order);
        verify(notificationService).createNotification(
                eq("Đơn hàng chuyển thừa tiền"),
                contains("chuyển thừa 50,000đ"),
                eq("ORDER"),
                eq("ORD_A1B2C3D4")
        );
    }

    @Test
    @DisplayName("4. Chuyển thừa khi REVIEW_REQUIRED: Ghi đúng 'đang chờ Admin kiểm tra', không nói đã giao hàng")
    void overpaid_whenReviewRequired_shouldNotClaimDelivered() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PENDING")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(123456L)
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(orderService.confirmPayment("ORD_A1B2C3D4")).thenReturn(OrderService.ConfirmPaymentResult.REVIEW_REQUIRED);

        processor.processWebhookInTransaction(new BigDecimal("120000"), "ORD_A1B2C3D4", "TX_1004");

        assertTrue(order.getAdminNote().contains("Thanh toán đơn đang chờ Admin kiểm tra"));
        assertFalse(order.getAdminNote().contains("đã giao hàng"));
    }

    @Test
    @DisplayName("5. Chuyển thừa nhưng không có Telegram ID: Ghi chú yêu cầu đối soát và bắn notification")
    void overpaid_whenCustomerNotFound_shouldRecordReviewRequiredAndNotify() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PENDING")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(null)
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(orderService.confirmPayment("ORD_A1B2C3D4")).thenReturn(OrderService.ConfirmPaymentResult.DELIVERY_PENDING);

        processor.processWebhookInTransaction(new BigDecimal("130000"), "ORD_A1B2C3D4", "TX_1005");

        verify(walletService, never()).deposit(any(), any(), any(), any());
        assertTrue(order.getAdminNote().contains("không tìm thấy thông tin Telegram để cộng phần tiền thừa vào ví. Yêu cầu Admin đối soát."));
        verify(notificationService).createNotification(
                eq("Giao dịch cần đối soát"),
                contains("chuyển thừa 30,000đ"),
                eq("ORDER"),
                eq("ORD_A1B2C3D4")
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"DELIVERY_PENDING", "COMPLETED", "CANCELLED", "EXPIRED"})
    @DisplayName("6. Chuyển tiền vào 4 trạng thái đơn cũ: Cộng toàn bộ vào ví, dịch đúng trạng thái và giữ nguyên status đơn")
    void oldOrderPayment_shouldCreditFullAmountAndPreserveOriginalStatus(String originalStatus) {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status(originalStatus)
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(123456L)
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));

        processor.processWebhookInTransaction(new BigDecimal("100000"), "ORD_A1B2C3D4", "TX_1006");

        verify(walletService).deposit(eq(123456L), eq(new BigDecimal("100000")), eq("ORD_A1B2C3D4_EXTRA"), eq("SEPAY_EXTRA_TX_1006"));
        assertEquals(originalStatus, order.getStatus(), "Trạng thái gốc của đơn phải được bảo toàn");
        assertTrue(order.getAdminNote().contains("[THANH TOÁN TỰ ĐỘNG]"));
        verify(notificationService).createNotification(
                contains("Thanh toán đơn"),
                contains("100,000đ"),
                eq("ORDER"),
                eq("ORD_A1B2C3D4")
        );
    }

    @Test
    @DisplayName("7. Đơn cũ nhận tiền nhưng không có Telegram ID: Ghi note, lưu DB và bắn notification đối soát")
    void oldOrderPayment_whenCustomerNotFound_shouldRecordReviewRequiredAndNotify() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("CANCELLED")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(null)
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));

        processor.processWebhookInTransaction(new BigDecimal("100000"), "ORD_A1B2C3D4", "TX_1007");

        verify(walletService, never()).deposit(any(), any(), any(), any());
        assertTrue(order.getAdminNote().contains("không tìm thấy thông tin Telegram để cộng tiền vào ví. Yêu cầu Admin đối soát."));
        verify(orderRepository).save(order);
        verify(notificationService).createNotification(
                eq("Giao dịch cần đối soát"),
                contains("đã hủy"),
                eq("ORDER"),
                eq("ORD_A1B2C3D4")
        );
    }
}
