package com.botshop.voucher.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

// Service so sánh chuỗi chính xác ("PRODUCTS", "SPECIFIC"): giá trị lạ như "products" sẽ lọt qua giới hạn
// sản phẩm/khách, nên enum phải được chặn ngay tại DTO. Ràng buộc chéo (% <= 100, ngày) nằm ở VoucherService.
@Getter
@Setter
public class VoucherCreateRequest {

    @NotBlank(message = "Mã code không được để trống")
    @Size(max = 50, message = "Mã code tối đa 50 ký tự")
    private String code;

    private String description;

    @NotNull(message = "Loại giảm giá không được để trống")
    @Pattern(regexp = "PERCENT|FIXED", message = "Loại giảm giá phải là PERCENT hoặc FIXED")
    private String discountType;

    @NotNull(message = "Giá trị giảm không được để trống")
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

    private List<Long> productIds;   // Khi scope = PRODUCTS
    private List<Long> customerIds;  // Khi target = SPECIFIC
}
