package com.botshop.payment.service;

import com.botshop.bot.BotMessageSender;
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

    @ParameterizedTest
    @ValueSource(strings = {
            "ORD 1A2B3C4D",
            "ord-1a2b3c4d",
            "ORD.1A2B3C4D",
            "ORD1A2B3C4D",
            "NGUYEN VAN A CHUYEN TIEN ORD_1A2B3C4D FT2609",
    })
    @DisplayName("8. Mã đơn bị ngân hàng/khách đổi dấu phân cách vẫn được nhận diện và chuẩn hóa về ORD_xxx")
    void paymentCode_withLooseSeparator_shouldMatchNormalizedOrderCode(String content) {
        when(orderRepository.findByOrderCodeForUpdate("ORD_1A2B3C4D")).thenReturn(Optional.empty());

        processor.processWebhookInTransaction(new BigDecimal("100000"), content, "TX_2001");

        verify(orderRepository).findByOrderCodeForUpdate("ORD_1A2B3C4D");
    }

    @ParameterizedTest
    @ValueSource(strings = {"XORD1A2B3C4D", "ORD_1A2B3C4DE", "ORD__1A2B3C4D"})
    @DisplayName("9. Mã dính liền ký tự khác không được nhận diện nhầm")
    void paymentCode_embeddedInOtherToken_shouldNotMatch(String content) {
        processor.processWebhookInTransaction(new BigDecimal("100000"), content, "TX_2002");

        ArgumentCaptor<PaymentWebhookEvent> captor = ArgumentCaptor.forClass(PaymentWebhookEvent.class);
        verify(webhookEventRepository).save(captor.capture());
        verify(orderRepository, never()).findByOrderCodeForUpdate(anyString());
        assertEquals("NO_PAYMENT_CODE", captor.getValue().getErrorCode());
    }

    @Test
    @DisplayName("10. Nội dung CK không có mã: REVIEW_REQUIRED và bắn notification đối soát cho Admin")
    void noPaymentCode_shouldNotifyAdminForReconciliation() {
        processor.processWebhookInTransaction(new BigDecimal("250000"), "Nguyen Van A chuyen tien", "TX_2003");

        verify(notificationService).createNotification(
                eq("Giao dịch cần đối soát"),
                contains("250,000đ"),
                eq("PAYMENT_REVIEW"),
                eq("TX_2003")
        );
    }

    @Test
    @DisplayName("12. Đủ tiền nhưng confirm REVIEW_REQUIRED: event PAYMENT_APPLIED_REVIEW_REQUIRED, không cộng ví")
    void paid_whenConfirmReviewRequired_shouldNotBeResolvable() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PENDING")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(123456L)
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(orderService.confirmPayment("ORD_A1B2C3D4")).thenReturn(OrderService.ConfirmPaymentResult.REVIEW_REQUIRED);

        processor.processWebhookInTransaction(new BigDecimal("100000"), "ORD_A1B2C3D4", "TX_3001");

        ArgumentCaptor<PaymentWebhookEvent> captor = ArgumentCaptor.forClass(PaymentWebhookEvent.class);
        verify(webhookEventRepository, atLeastOnce()).save(captor.capture());
        assertEquals("PAYMENT_APPLIED_REVIEW_REQUIRED", captor.getValue().getStatus());
        assertEquals("ORDER_DELIVERY_REVIEW_REQUIRED", captor.getValue().getErrorCode());
        verify(walletService, never()).deposit(any(), any(), any(), any());
        verify(notificationService).createNotification(
                eq("Giao dịch cần đối soát"),
                contains("KHÔNG cộng ví"),
                eq("PAYMENT_REVIEW"),
                eq("TX_3001")
        );
    }

    @Test
    @DisplayName("13. Chuyển thừa, không có Telegram ID: event SURPLUS_REVIEW_REQUIRED (chỉ được cộng phần thừa)")
    void overpaid_whenCustomerNotFound_shouldMarkSurplusOnly() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PENDING")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(null)
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(orderService.confirmPayment("ORD_A1B2C3D4")).thenReturn(OrderService.ConfirmPaymentResult.DELIVERY_PENDING);

        processor.processWebhookInTransaction(new BigDecimal("130000"), "ORD_A1B2C3D4", "TX_3002");

        ArgumentCaptor<PaymentWebhookEvent> captor = ArgumentCaptor.forClass(PaymentWebhookEvent.class);
        verify(webhookEventRepository, atLeastOnce()).save(captor.capture());
        assertEquals("SURPLUS_REVIEW_REQUIRED", captor.getValue().getStatus());
        assertEquals("CUSTOMER_NOT_FOUND_FOR_SURPLUS", captor.getValue().getErrorCode());
    }

    @Test
    @DisplayName("14. Thiếu tiền, không có Telegram ID: hủy đơn + nhả kho, event REVIEW_REQUIRED (tiền chưa áp vào đơn)")
    void underpaid_whenCustomerNotFound_shouldCancelOrderInsteadOfMarkingPaid() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PENDING")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(null)
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));

        processor.processWebhookInTransaction(new BigDecimal("40000"), "ORD_A1B2C3D4", "TX_3003");

        assertEquals("CANCELLED_UNDERPAID", order.getStatus());
        verify(cancellationService).releaseOnlyReservedAccounts(order);
        verify(walletService, never()).deposit(any(), any(), any(), any());

        ArgumentCaptor<PaymentWebhookEvent> captor = ArgumentCaptor.forClass(PaymentWebhookEvent.class);
        verify(webhookEventRepository, atLeastOnce()).save(captor.capture());
        assertEquals("REVIEW_REQUIRED", captor.getValue().getStatus());
        assertEquals("CUSTOMER_NOT_FOUND", captor.getValue().getErrorCode());
    }

    @Test
    @DisplayName("15. Đơn đã ở trạng thái khác PENDING nhận thêm tiền: REVIEW_REQUIRED + ORDER_NOT_PAYABLE_STATE")
    void payment_toNonPayableOrder_shouldTagErrorCode() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PAID_REVIEW_REQUIRED")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(123456L)
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));

        processor.processWebhookInTransaction(new BigDecimal("100000"), "ORD_A1B2C3D4", "TX_3004");

        ArgumentCaptor<PaymentWebhookEvent> captor = ArgumentCaptor.forClass(PaymentWebhookEvent.class);
        verify(webhookEventRepository, atLeastOnce()).save(captor.capture());
        assertEquals("REVIEW_REQUIRED", captor.getValue().getStatus());
        assertEquals("ORDER_NOT_PAYABLE_STATE", captor.getValue().getErrorCode());
    }

    @Test
    @DisplayName("16. Lỗi khi gửi Telegram không làm hỏng xử lý webhook")
    void telegramFailure_shouldNotBreakWebhookProcessing() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("PENDING")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(123456L)
                .telegramMessageId(77)
                .build();

        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(orderService.confirmPayment("ORD_A1B2C3D4")).thenReturn(OrderService.ConfirmPaymentResult.DELIVERY_PENDING);
        doThrow(new RuntimeException("telegram down")).when(messageSender).deleteMessage(any(), anyLong(), anyInt());

        PaymentWebhookFacade.WebhookResult result = assertDoesNotThrow(() ->
                processor.processWebhookInTransaction(new BigDecimal("100000"), "ORD_A1B2C3D4", "TX_3005"));

        assertEquals(PaymentWebhookFacade.WebhookResult.SUCCESS, result);
    }

    @Test
    @DisplayName("11. Đơn không tồn tại: UNMATCHED và bắn notification đối soát")
    void orderNotFound_shouldNotifyAdminForReconciliation() {
        when(orderRepository.findByOrderCodeForUpdate("ORD_DEADBEEF")).thenReturn(Optional.empty());

        processor.processWebhookInTransaction(new BigDecimal("50000"), "ORD_DEADBEEF", "TX_2004");

        verify(notificationService).createNotification(
                eq("Giao dịch cần đối soát"),
                contains("ORD_DEADBEEF"),
                eq("PAYMENT_REVIEW"),
                eq("TX_2004")
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"DELIVERY_PENDING", "COMPLETED", "PAID_MANUAL_PENDING"})
    @DisplayName("19. Đơn đã duyệt tay nhận thêm webhook cùng mã: KHÔNG tự cộng ví, bắt đối soát")
    void manuallyConfirmedOrder_shouldRequireReviewInsteadOfCreditingWallet(String status) {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status(status)
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(123456L)
                .paymentConfirmedManually(true)
                .manualPaymentRef("FT2609150001")
                .build();
        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));

        processor.processWebhookInTransaction(new BigDecimal("100000"), "ORD_A1B2C3D4", "TX_5001");

        verify(walletService, never()).deposit(anyLong(), any(), anyString(), anyString());
        verify(orderService, never()).confirmPayment(anyString());
        ArgumentCaptor<PaymentWebhookEvent> captor = ArgumentCaptor.forClass(PaymentWebhookEvent.class);
        verify(webhookEventRepository, atLeastOnce()).save(captor.capture());
        assertEquals("REVIEW_REQUIRED", captor.getValue().getStatus());
        assertEquals("ORDER_CONFIRMED_MANUALLY", captor.getValue().getErrorCode());
        assertTrue(order.getAdminNote().contains("FT2609150001"));
        verify(notificationService).createNotification(eq("Giao dịch cần đối soát"), contains("FT2609150001"),
                eq("PAYMENT_REVIEW"), eq("TX_5001"));
    }

    @Test
    @DisplayName("20. Đơn COMPLETED KHÔNG duyệt tay nhận thêm tiền: vẫn tự cộng ví như cũ")
    void completedOrderWithoutManualFlag_shouldStillCreditWallet() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_A1B2C3D4")
                .status("COMPLETED")
                .totalAmount(new BigDecimal("100000"))
                .customerTelegramId(123456L)
                .build();
        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));

        processor.processWebhookInTransaction(new BigDecimal("100000"), "ORD_A1B2C3D4", "TX_5002");

        verify(walletService).deposit(123456L, new BigDecimal("100000"), "ORD_A1B2C3D4_EXTRA", "SEPAY_EXTRA_TX_5002");
    }

    @ParameterizedTest
    @ValueSource(strings = {"NAP_1A2B3C4D5E6F", "nap 1a2b3c4d5e6f chuyen tien", "NAP-1A2B3C4D5E6F"})
    @DisplayName("17. Mã nạp mới 12 hex được nhận diện đủ, không bị cắt còn 8 ký tự")
    void newTwelveHexDepositCode_shouldMatchFullCode(String content) {
        when(walletTransactionRepository.findFirstByReferenceCodeAndTypeOrderByIdAsc(anyString(), eq("DEPOSIT_REQUEST")))
                .thenReturn(Optional.empty());

        processor.processWebhookInTransaction(new BigDecimal("50000"), content, "TX_4001");

        verify(walletTransactionRepository)
                .findFirstByReferenceCodeAndTypeOrderByIdAsc("NAP_1A2B3C4D5E6F", "DEPOSIT_REQUEST");
    }

    @Test
    @DisplayName("18. Mã nạp cũ 8 hex vẫn được nhận diện")
    void legacyEightHexDepositCode_shouldStillMatch() {
        when(walletTransactionRepository.findFirstByReferenceCodeAndTypeOrderByIdAsc(anyString(), eq("DEPOSIT_REQUEST")))
                .thenReturn(Optional.empty());

        processor.processWebhookInTransaction(new BigDecimal("50000"), "NAP_1A2B3C4D", "TX_4002");

        verify(walletTransactionRepository)
                .findFirstByReferenceCodeAndTypeOrderByIdAsc("NAP_1A2B3C4D", "DEPOSIT_REQUEST");
    }
}
