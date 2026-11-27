package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.voucher.repository.VoucherRepository;
import com.botshop.voucher.service.VoucherService;
import com.botshop.wallet.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CheckoutProcessorCostSnapshotTest {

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

    @BeforeEach
    void setUp() {
        when(customerRepository.findByTelegramIdForUpdate(100L))
                .thenReturn(Optional.of(TelegramCustomer.builder().id(1L).telegramId(100L).build()));
        when(paymentConfigRepository.findByIsDefaultTrue()).thenReturn(Optional.empty());
        when(orderRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(orderItemRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void autoCheckoutSnapshotsFifoBatchCostsAndFallsBackToProductDefault() {
        Product product = Product.builder()
                .id(10L)
                .name("ChatGPT")
                .price(new BigDecimal("100000"))
                .costPrice(new BigDecimal("60000"))
                .isActive(true)
                .deliveryMode("AUTO")
                .build();
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));

        Account batch1 = Account.builder().id(1L).product(product).status("AVAILABLE").costPrice(new BigDecimal("50000")).build();
        Account batch2 = Account.builder().id(2L).product(product).status("AVAILABLE").costPrice(null).build();
        when(accountRepository.findByProductIdAndStatusOrderByIdAscForUpdate(10L, "AVAILABLE", PageRequest.of(0, 2)))
                .thenReturn(List.of(batch1, batch2));

        OrderTable order = processor.processCheckoutInTransaction(100L, 10L, 2, "BANK_TRANSFER", "req-auto-cost");

        // 50,000 (batch1) + 60,000 (fallback to product default) = 110,000
        assertEquals(0, new BigDecimal("110000").compareTo(order.getCostTotal()));
        OrderItem item = order.getItems().get(0);
        assertEquals(0, new BigDecimal("110000").compareTo(item.getCostTotal()));
    }

    @Test
    void manualCheckoutSnapshotsProductDefaultCostMultipliedByQuantity() {
        Product product = Product.builder()
                .id(11L)
                .name("Canva Manual")
                .price(new BigDecimal("40000"))
                .costPrice(new BigDecimal("15000"))
                .isActive(true)
                .deliveryMode("MANUAL")
                .build();
        when(productRepository.findById(11L)).thenReturn(Optional.of(product));
        when(productRepository.reserveManualStock(11L, 3)).thenReturn(1);

        OrderTable order = processor.processCheckoutInTransaction(100L, 11L, 3, "BANK_TRANSFER", "req-manual-cost");

        assertEquals(0, new BigDecimal("45000").compareTo(order.getCostTotal()));
        assertEquals(0, new BigDecimal("45000").compareTo(order.getItems().get(0).getCostTotal()));
    }
}
