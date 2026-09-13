package com.botshop.voucher.service;

import com.botshop.voucher.entity.Voucher;
import com.botshop.voucher.entity.VoucherUsage;
import com.botshop.voucher.repository.VoucherRepository;
import com.botshop.voucher.repository.VoucherUsageRepository;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VoucherServiceReleaseUsageTest {

    @Mock
    private VoucherRepository voucherRepository;
    @Mock
    private VoucherUsageRepository voucherUsageRepository;

    @InjectMocks
    private VoucherService voucherService;

    private VoucherUsage usage() {
        return VoucherUsage.builder().id(1L).voucherId(10L).customerId(20L).orderId(30L)
                .discountAmount(new BigDecimal("50000")).build();
    }

    @Test
    @DisplayName("Hoàn lượt: giảm usedCount và xóa bản ghi usage của đơn")
    void releaseUsageForOrder_shouldDecrementAndDelete() {
        VoucherUsage usage = usage();
        Voucher voucher = Voucher.builder().id(10L).usedCount(3).build();
        when(voucherUsageRepository.findByOrderId(30L)).thenReturn(List.of(usage));
        when(voucherRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(voucher));

        int released = voucherService.releaseUsageForOrder(30L);

        assertEquals(1, released);
        assertEquals(2, voucher.getUsedCount());
        verify(voucherRepository).save(voucher);
        verify(voucherUsageRepository).delete(usage);
    }

    @Test
    @DisplayName("usedCount không bao giờ âm")
    void releaseUsageForOrder_shouldNotGoNegative() {
        Voucher voucher = Voucher.builder().id(10L).usedCount(0).build();
        when(voucherUsageRepository.findByOrderId(30L)).thenReturn(List.of(usage()));
        when(voucherRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(voucher));

        voucherService.releaseUsageForOrder(30L);

        assertEquals(0, voucher.getUsedCount());
    }

    @Test
    @DisplayName("Đơn không dùng voucher: không làm gì")
    void releaseUsageForOrder_noUsage_shouldDoNothing() {
        when(voucherUsageRepository.findByOrderId(30L)).thenReturn(List.of());

        assertEquals(0, voucherService.releaseUsageForOrder(30L));
        verify(voucherRepository, never()).save(any());
        verify(voucherUsageRepository, never()).delete(any());
    }
}
