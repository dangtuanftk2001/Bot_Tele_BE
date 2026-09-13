package com.botshop.order.service;

import com.botshop.account.repository.AccountRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.voucher.repository.VoucherRepository;
import com.botshop.voucher.service.VoucherService;
import com.botshop.wallet.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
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
class CheckoutProcessorPendingLimitTest {

    @Mock private ProductRepository productRepository;
    @Mock private TelegramCustomerRepository customerRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private OrderService orderService;
    @Mock private WalletService walletService;
    @Mock private PaymentConfigRepository paymentConfigRepository;
    @Mock private AccountRepository accountRepository;
    @Mock private VoucherService voucherService;
    @Mock private VoucherRepository voucherRepository;

    @InjectMocks
    private CheckoutProcessor processor;

    private static final long TELEGRAM_ID = 999L;

    @BeforeEach
    void setUp() {
        Product product = Product.builder().id(1L).name("Canva").price(new BigDecimal("50000"))
                .isActive(true).deliveryMode("MANUAL").build();
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        when(customerRepository.findByTelegramIdForUpdate(TELEGRAM_ID))
                .thenReturn(Optional.of(TelegramCustomer.builder().id(5L).telegramId(TELEGRAM_ID).build()));
    }

    private void config(int maxPending) {
        PaymentConfig config = PaymentConfig.builder().maxPendingOrdersPerCustomer(maxPending).build();
        when(paymentConfigRepository.findByIsDefaultTrue()).thenReturn(Optional.of(config));
    }

    private void stubUntilStockReservation() {
        when(orderRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(orderItemRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(productRepository.reserveManualStock(1L, 1)).thenReturn(0); // dừng flow bằng lỗi hết kho
    }

    @Test
    @DisplayName("Chuyển khoản khi đã đạt giới hạn đơn chờ: chặn trước khi tạo đơn/giữ kho")
    void bankTransfer_atLimit_shouldReject() {
        config(2);
        when(orderRepository.countByCustomerTelegramIdAndStatus(TELEGRAM_ID, "PENDING")).thenReturn(2L);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                processor.processCheckoutInTransaction(TELEGRAM_ID, 1L, 1, "BANK_TRANSFER", "req-1"));

        assertTrue(ex.getMessage().contains("tối đa 2"));
        verify(orderRepository, never()).saveAndFlush(any());
        verify(productRepository, never()).reserveManualStock(anyLong(), anyInt());
    }

    @Test
    @DisplayName("Chuyển khoản dưới giới hạn: cho tạo đơn")
    void bankTransfer_belowLimit_shouldPassLimitCheck() {
        config(2);
        when(orderRepository.countByCustomerTelegramIdAndStatus(TELEGRAM_ID, "PENDING")).thenReturn(1L);
        stubUntilStockReservation();

        RuntimeException ex = assertThrows(RuntimeException.class, () ->
                processor.processCheckoutInTransaction(TELEGRAM_ID, 1L, 1, "BANK_TRANSFER", "req-2"));

        assertTrue(ex.getMessage().contains("tồn kho"));
        verify(orderRepository).saveAndFlush(any());
    }

    @Test
    @DisplayName("Thanh toán ví không bị giới hạn đơn chờ (đơn ví không nằm ở PENDING)")
    void wallet_shouldIgnoreLimit() {
        config(1);
        stubUntilStockReservation();

        assertThrows(RuntimeException.class, () ->
                processor.processCheckoutInTransaction(TELEGRAM_ID, 1L, 1, "WALLET", "req-3"));

        verify(orderRepository, never()).countByCustomerTelegramIdAndStatus(anyLong(), anyString());
        verify(orderRepository).saveAndFlush(any());
    }

    @Test
    @DisplayName("Giới hạn = 0: không giới hạn, không đếm đơn")
    void zeroLimit_shouldNotCount() {
        config(0);
        stubUntilStockReservation();

        assertThrows(RuntimeException.class, () ->
                processor.processCheckoutInTransaction(TELEGRAM_ID, 1L, 1, "BANK_TRANSFER", "req-4"));

        verify(orderRepository, never()).countByCustomerTelegramIdAndStatus(anyLong(), anyString());
    }
}
