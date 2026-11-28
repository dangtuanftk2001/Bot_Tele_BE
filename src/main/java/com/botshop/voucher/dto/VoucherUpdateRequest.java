package com.botshop.voucher.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

// Xem ghi chú ở VoucherCreateRequest: enum phải chặn tại DTO vì service so sánh chuỗi chính xác
@Getter
@Setter
public class VoucherUpdateRequest {

    private String description;

    @Pattern(regexp = "PERCENT|FIXED", message = "Loại giảm giá phải là PERCENT hoặc FIXED")
    private String discountType;

    @Positive(message = "Giá trị giảm phải lớn hơn 0")
    private BigDecimal discountValue;

    @PositiveOrZero(message = "Mức giảm tối đa không được âm")
    private BigDecimal maxDiscountAmount;

    @PositiveOrZero(message = "Giá trị đơn tối thiểu không được âm")
    private BigDecimal minOrderAmount;

    @Pattern(regexp = "ALL|PRODUCTS", message = "Phạm vi phải là ALL hoặc PRODUCTS")
    private String scope;

    @Pattern(regexp = "PUBLIC|SPECIFIC", message = "Đối tượng phải là PUBLIC hoặc SPECIFIC")
    private String target;

    @Min(value = 1, message = "Tổng số lượt phải lớn hơn 0 (để trống nếu không giới hạn)")
    private Integer totalQuantity;

    @Min(value = 1, message = "Số lượt mỗi khách phải lớn hơn 0")
    private Integer maxUsagePerCustomer;

    private LocalDateTime startDate;
    private LocalDateTime endDate;

    private Boolean autoApply;

    private List<Long> productIds;
    private List<Long> customerIds;
}
