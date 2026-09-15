package com.botshop.voucher.service;

import com.botshop.common.exception.BusinessException;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.product.repository.ProductRepository;
import com.botshop.voucher.dto.VoucherCreateRequest;
import com.botshop.voucher.entity.Voucher;
import com.botshop.voucher.repository.VoucherRepository;
import com.botshop.voucher.repository.VoucherUsageRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VoucherServiceValidationTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @Mock private VoucherRepository voucherRepository;
    @Mock private VoucherUsageRepository voucherUsageRepository;
    @Mock private ProductRepository productRepository;
    @Mock private TelegramCustomerRepository customerRepository;
    @Mock private OrderRepository orderRepository;

    @InjectMocks
    private VoucherService voucherService;

    private VoucherCreateRequest request(String type, String value) {
        VoucherCreateRequest request = new VoucherCreateRequest();
        request.setCode("GIAM10");
        request.setDiscountType(type);
        request.setDiscountValue(new BigDecimal(value));
        request.setScope("ALL");
        request.setTarget("PUBLIC");
        return request;
    }

    private Set<String> violatedFields(VoucherCreateRequest request) {
        return VALIDATOR.validate(request).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(java.util.stream.Collectors.toSet());
    }

    @Test
    @DisplayName("DTO: chữ thường 'products'/'specific' và loại lạ bị chặn (trước đây lọt qua giới hạn sản phẩm/khách)")
    void dto_shouldRejectUnknownEnumValues() {
        VoucherCreateRequest request = request("percent", "10");
        request.setScope("products");
        request.setTarget("specific");

        assertEquals(Set.of("discountType", "scope", "target"), violatedFields(request));
    }

    @Test
    @DisplayName("DTO: giá trị giảm âm, mức giảm tối đa âm, số lượt 0 bị chặn")
    void dto_shouldRejectNegativeAmountsAndZeroQuantities() {
        VoucherCreateRequest request = request("FIXED", "-5000");
        request.setMaxDiscountAmount(new BigDecimal("-1"));
        request.setTotalQuantity(0);
        request.setMaxUsagePerCustomer(0);

        assertEquals(Set.of("discountValue", "maxDiscountAmount", "totalQuantity", "maxUsagePerCustomer"),
                violatedFields(request));
    }

    @Test
    @DisplayName("Service: PERCENT > 100 bị chặn, không lưu")
    void create_percentOver100_shouldBeRejected() {
        when(voucherRepository.findByCodeAndIsDeletedFalse("GIAM10")).thenReturn(Optional.empty());

        assertThrows(BusinessException.class, () -> voucherService.createVoucher(request("PERCENT", "150")));
        verify(voucherRepository, never()).save(any());
    }

    @Test
    @DisplayName("Service: ngày bắt đầu sau ngày kết thúc bị chặn")
    void create_startAfterEnd_shouldBeRejected() {
        when(voucherRepository.findByCodeAndIsDeletedFalse("GIAM10")).thenReturn(Optional.empty());
        VoucherCreateRequest request = request("FIXED", "5000");
        request.setStartDate(LocalDateTime.of(2026, 10, 2, 0, 0));
        request.setEndDate(LocalDateTime.of(2026, 10, 1, 0, 0));

        assertThrows(BusinessException.class, () -> voucherService.createVoucher(request));
        verify(voucherRepository, never()).save(any());
    }

    @Test
    @DisplayName("Service: voucher theo sản phẩm mà danh sách rỗng bị chặn (tránh áp cho mọi sản phẩm hoặc không áp được)")
    void create_productsScopeWithoutProducts_shouldBeRejected() {
        when(voucherRepository.findByCodeAndIsDeletedFalse("GIAM10")).thenReturn(Optional.empty());
        when(productRepository.findAllById(anyList())).thenReturn(List.of());
        VoucherCreateRequest request = request("FIXED", "5000");
        request.setScope("PRODUCTS");
        request.setProductIds(List.of(999L));

        assertThrows(BusinessException.class, () -> voucherService.createVoucher(request));
        verify(voucherRepository, never()).save(any());
    }

    @Test
    @DisplayName("Service: voucher hợp lệ được lưu")
    void create_validVoucher_shouldBeSaved() {
        when(voucherRepository.findByCodeAndIsDeletedFalse("GIAM10")).thenReturn(Optional.empty());
        when(voucherRepository.save(any(Voucher.class))).thenAnswer(inv -> inv.getArgument(0));

        assertNotNull(voucherService.createVoucher(request("PERCENT", "100")));
        verify(voucherRepository).save(any(Voucher.class));
    }
}
