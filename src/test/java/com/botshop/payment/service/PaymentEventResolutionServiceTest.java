package com.botshop.payment.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderService;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.service.WalletService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentEventResolutionServiceTest {

    @Mock private PaymentWebhookEventRepository eventRepository;
    @Mock private WalletService walletService;
    @Mock private OrderService orderService;
    @Mock private OrderRepository orderRepository;
    @Mock private BotMessageSender messageSender;
    @Mock private TelegramCustomerRepository customerRepository;
    @Mock private StepUpAuthService stepUpAuthService;

    @InjectMocks
    private PaymentEventResolutionService service;

    private PaymentWebhookEvent event(String status, String amount, String referenceCode) {
        return PaymentWebhookEvent.builder()
                .id(50L)
                .provider("SEPAY")
                .providerTransactionId("TX_50")
                .amount(new BigDecimal(amount))
                .status(status)
                .referenceCode(referenceCode)
                .build();
    }

    @Test
    @DisplayName("Tiền đã áp vào đơn (PAYMENT_APPLIED_REVIEW_REQUIRED): cấm cộng ví lần 2")
    void creditWallet_whenPaymentAlreadyApplied_shouldReject() {
        PaymentWebhookEvent ev = event("PAYMENT_APPLIED_REVIEW_REQUIRED", "100000", "ORD_A1B2C3D4");
        when(eventRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(ev));

        assertThrows(BusinessException.class, () -> service.creditWallet(50L, 777L, "note", "admin"));

        verify(walletService, never()).deposit(any(), any(), any(), any());
        assertEquals("PAYMENT_APPLIED_REVIEW_REQUIRED", ev.getStatus());
    }

    @Test
    @DisplayName("SURPLUS_REVIEW_REQUIRED: chỉ cộng phần thừa so với tổng đơn")
    void creditWallet_whenSurplusOnly_shouldCreditOnlySurplus() {
        PaymentWebhookEvent ev = event("SURPLUS_REVIEW_REQUIRED", "130000", "ORD_A1B2C3D4");
        OrderTable order = OrderTable.builder().id(1L).orderCode("ORD_A1B2C3D4").status("DELIVERY_PENDING")
                .totalAmount(new BigDecimal("100000")).build();
        when(eventRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(ev));
        when(customerRepository.findByTelegramId(777L)).thenReturn(Optional.of(TelegramCustomer.builder().id(9L).telegramId(777L).build()));
        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(walletService.deposit(anyLong(), any(), anyString(), anyString()))
                .thenReturn(WalletTransaction.builder().balanceAfter(new BigDecimal("30000")).build());
        when(eventRepository.save(any(PaymentWebhookEvent.class))).thenAnswer(inv -> inv.getArgument(0));

        service.creditWallet(50L, 777L, "note", "admin");

        verify(walletService).deposit(eq(777L), eq(new BigDecimal("30000")), eq("PAYMENT_EVENT_50"), eq("PAYMENT_EVENT_CREDIT_50"));
        assertEquals("RESOLVED_CREDITED", ev.getStatus());
        verify(stepUpAuthService).audit(eq("admin"), eq("PAYMENT_EVENT_CREDIT_WALLET"), eq("50"), contains("30,000"));
    }

    @Test
    @DisplayName("Telegram ID không tồn tại: báo lỗi 400, không cộng ví")
    void creditWallet_whenCustomerNotFound_shouldReject() {
        PaymentWebhookEvent ev = event("REVIEW_REQUIRED", "100000", null);
        when(eventRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(ev));
        when(customerRepository.findByTelegramId(999L)).thenReturn(Optional.empty());

        BusinessException ex = assertThrows(BusinessException.class, () -> service.creditWallet(50L, 999L, "note", "admin"));

        assertTrue(ex.getMessage().contains("999"));
        verify(walletService, never()).deposit(any(), any(), any(), any());
    }

    @Test
    @DisplayName("REVIEW_REQUIRED (tiền chưa áp vào đâu): cộng toàn bộ số tiền")
    void creditWallet_whenUnapplied_shouldCreditFullAmount() {
        PaymentWebhookEvent ev = event("REVIEW_REQUIRED", "100000", null);
        when(eventRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(ev));
        when(customerRepository.findByTelegramId(777L)).thenReturn(Optional.of(TelegramCustomer.builder().id(9L).telegramId(777L).build()));
        when(walletService.deposit(anyLong(), any(), anyString(), anyString()))
                .thenReturn(WalletTransaction.builder().balanceAfter(new BigDecimal("100000")).build());
        when(eventRepository.save(any(PaymentWebhookEvent.class))).thenAnswer(inv -> inv.getArgument(0));

        service.creditWallet(50L, 777L, "note", "admin");

        verify(walletService).deposit(eq(777L), eq(new BigDecimal("100000")), anyString(), anyString());
        verifyNoInteractions(orderRepository);
    }

    @Test
    @DisplayName("Ghép đơn không áp dụng cho giao dịch chỉ còn phần thừa")
    void linkOrder_whenSurplusOnly_shouldReject() {
        PaymentWebhookEvent ev = event("SURPLUS_REVIEW_REQUIRED", "130000", "ORD_A1B2C3D4");
        when(eventRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(ev));

        assertThrows(BusinessException.class, () -> service.linkOrder(50L, "ORD_OTHER001", "note", "admin"));

        verify(orderService, never()).confirmPayment(anyString());
    }

    @Test
    @DisplayName("Ghép 150k vào đơn 100k mà đơn cần review giao hàng: vẫn cộng 50k tiền thừa vào ví")
    void linkOrder_whenReviewRequiredWithSurplus_shouldStillCreditSurplus() {
        PaymentWebhookEvent ev = event("REVIEW_REQUIRED", "150000", null);
        OrderTable order = OrderTable.builder().id(1L).orderCode("ORD_A1B2C3D4").status("PENDING")
                .totalAmount(new BigDecimal("100000"))
                .customer(TelegramCustomer.builder().id(9L).telegramId(777L).build()) // không có customerTelegramId: dùng fallback
                .build();
        when(eventRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(ev));
        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(orderService.confirmPayment("ORD_A1B2C3D4")).thenReturn(OrderService.ConfirmPaymentResult.REVIEW_REQUIRED);
        when(eventRepository.save(any(PaymentWebhookEvent.class))).thenAnswer(inv -> inv.getArgument(0));

        service.linkOrder(50L, "ORD_A1B2C3D4", null, "admin");

        verify(walletService).deposit(777L, new BigDecimal("50000"), "PAYMENT_EVENT_50_SURPLUS", "PAYMENT_EVENT_50_SURPLUS");
        assertEquals("PAYMENT_APPLIED_REVIEW_REQUIRED", ev.getStatus());
        assertTrue(ev.getResolutionNote().contains("50,000"));
    }

    @Test
    @DisplayName("Ghép đúng số tiền vào đơn cần review: không cộng gì thêm")
    void linkOrder_whenReviewRequiredWithoutSurplus_shouldNotDeposit() {
        PaymentWebhookEvent ev = event("REVIEW_REQUIRED", "100000", null);
        OrderTable order = OrderTable.builder().id(1L).orderCode("ORD_A1B2C3D4").status("PENDING")
                .totalAmount(new BigDecimal("100000")).customerTelegramId(777L).build();
        when(eventRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(ev));
        when(orderRepository.findByOrderCodeForUpdate("ORD_A1B2C3D4")).thenReturn(Optional.of(order));
        when(orderService.confirmPayment("ORD_A1B2C3D4")).thenReturn(OrderService.ConfirmPaymentResult.REVIEW_REQUIRED);
        when(eventRepository.save(any(PaymentWebhookEvent.class))).thenAnswer(inv -> inv.getArgument(0));

        service.linkOrder(50L, "ORD_A1B2C3D4", null, "admin");

        verifyNoInteractions(walletService);
    }
}
