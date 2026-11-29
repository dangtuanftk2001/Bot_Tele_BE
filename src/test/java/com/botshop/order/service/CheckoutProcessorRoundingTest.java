package com.botshop.order.service;

import com.botshop.account.repository.AccountRepository;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.entity.OrderTable;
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
class CheckoutProcessorRoundingTest {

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
        Product product = Product.builder().id(1L).name("Canva").price(new BigDecimal("33333"))
                .isActive(true).deliveryMode("MANUAL").build();
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        when(customerRepository.findByTelegramIdForUpdate(TELEGRAM_ID))
                .thenReturn(Optional.of(TelegramCustomer.builder().id(5L).telegramId(TELEGRAM_ID).build()));
        when(orderRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(orderItemRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(productRepository.reserveManualStock(1L, 1)).thenReturn(0); // dừng flow sau khi đã lưu đơn
    }

    private OrderTable checkoutAndCaptureOrder(PaymentConfig config) {
        when(paymentConfigRepository.findByIsDefaultTrue()).thenReturn(Optional.of(config));
        assertThrows(RuntimeException.class, () ->
                processor.processCheckoutInTransaction(TELEGRAM_ID, 1L, 1, "BANK_TRANSFER", "req-round"));
        ArgumentCaptor<OrderTable> captor = ArgumentCaptor.forClass(OrderTable.class);
        verify(orderRepository).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("Phí PERCENT làm tròn LÊN về đồng nguyên: 33.333đ x 1,5% = 499,995 -> 500đ")
    void percentFee_shouldRoundUpToWholeDong() {
        OrderTable order = checkoutAndCaptureOrder(PaymentConfig.builder()
                .bankFeeType("PERCENT").bankFeeAmount(new BigDecimal("1.5")).build());

        assertEquals(0, new BigDecimal("500").compareTo(order.getFeeAmount()));
        assertEquals(0, new BigDecimal("33833").compareTo(order.getTotalAmount()));
        assertTrue(order.getTotalAmount().stripTrailingZeros().scale() <= 0, "Tổng đơn không được có phần lẻ");
    }

    @Test
    @DisplayName("Phí FIXED có phần lẻ cũng làm tròn lên")
    void fixedFeeWithFraction_shouldRoundUp() {
        OrderTable order = checkoutAndCaptureOrder(PaymentConfig.builder()
                .bankFeeType("FIXED").bankFeeAmount(new BigDecimal("1000.40")).build());

        assertEquals(0, new BigDecimal("1001").compareTo(order.getFeeAmount()));
        assertTrue(order.getTotalAmount().stripTrailingZeros().scale() <= 0);
    }

    @Test
    @DisplayName("Đơn giảm 100% qua Voucher miễn luôn phí chuyển khoản và thành FREE_VOUCHER 0đ")
    void hundredPercentVoucher_shouldWaiveBankFeeAndBecomeFreeVoucherOrder() {
        when(paymentConfigRepository.findByIsDefaultTrue()).thenReturn(Optional.of(
                PaymentConfig.builder().bankFeeType("FIXED").bankFeeAmount(new BigDecimal("2000")).build()));
        when(voucherService.validateAndCalculateDiscount(eq("FREE100"), eq(5L), eq(TELEGRAM_ID), eq(1L), eq(new BigDecimal("33333"))))
                .thenReturn(new BigDecimal("33333"));
        when(voucherRepository.findByCode("FREE100")).thenReturn(Optional.of(
                com.botshop.voucher.entity.Voucher.builder().id(88L).code("FREE100").build()));

        assertThrows(RuntimeException.class, () ->
                processor.processCheckoutInTransaction(TELEGRAM_ID, 1L, 1, "BANK_TRANSFER", "req-free100", "FREE100"));

        ArgumentCaptor<OrderTable> captor = ArgumentCaptor.forClass(OrderTable.class);
        verify(orderRepository).saveAndFlush(captor.capture());
        OrderTable order = captor.getValue();
        assertEquals(0, BigDecimal.ZERO.compareTo(order.getFeeAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(order.getTotalAmount()));
        assertEquals("FREE_VOUCHER", order.getPaymentMethod());
        assertEquals(0, new BigDecimal("33333").compareTo(order.getDiscountAmount()));
    }
}
