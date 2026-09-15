package com.botshop.voucher.service;

import com.botshop.order.repository.OrderRepository;
import com.botshop.voucher.entity.Voucher;
import com.botshop.voucher.repository.VoucherRepository;
import com.botshop.voucher.repository.VoucherUsageRepository;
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
class VoucherServiceDiscountRoundingTest {

    @Mock private VoucherRepository voucherRepository;
    @Mock private VoucherUsageRepository voucherUsageRepository;
    @Mock private OrderRepository orderRepository;

    @InjectMocks
    private VoucherService voucherService;

    private BigDecimal discountFor(Voucher voucher, String subtotal) {
        when(voucherRepository.findByCodeForUpdate("GIAM")).thenReturn(Optional.of(voucher));
        when(orderRepository.countByVoucherIdAndStatus(anyLong(), eq("PENDING"))).thenReturn(0L);
        when(voucherUsageRepository.countByVoucherIdAndCustomerId(anyLong(), anyLong())).thenReturn(0L);
        when(orderRepository.countByVoucherIdAndCustomerTelegramIdAndStatus(anyLong(), anyLong(), eq("PENDING"))).thenReturn(0L);
        return voucherService.validateAndCalculateDiscount("giam", 5L, 999L, 1L, new BigDecimal(subtotal));
    }

    @Test
    @DisplayName("PERCENT làm tròn XUỐNG: 10% của 33.333đ = 3.333,3 -> 3.333đ")
    void percentDiscount_shouldRoundDownToWholeDong() {
        Voucher voucher = Voucher.builder().id(1L).code("GIAM").discountType("PERCENT")
                .discountValue(new BigDecimal("10")).build();

        BigDecimal discount = discountFor(voucher, "33333");

        assertEquals(0, new BigDecimal("3333").compareTo(discount));
        assertTrue(discount.stripTrailingZeros().scale() <= 0);
    }

    @Test
    @DisplayName("FIXED có phần lẻ làm tròn xuống")
    void fixedDiscountWithFraction_shouldRoundDown() {
        Voucher voucher = Voucher.builder().id(1L).code("GIAM").discountType("FIXED")
                .discountValue(new BigDecimal("5000.90")).build();

        assertEquals(0, new BigDecimal("5000").compareTo(discountFor(voucher, "33333")));
    }
}
