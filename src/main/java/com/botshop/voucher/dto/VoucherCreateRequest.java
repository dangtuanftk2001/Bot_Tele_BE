package com.botshop.voucher.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@Setter
public class VoucherCreateRequest {

    @NotBlank(message = "Mã code không được để trống")
    private String code;

    private String description;

    @NotNull(message = "Loại giảm giá không được để trống")
    private String discountType; // "PERCENT" | "FIXED"

    @NotNull(message = "Giá trị giảm không được để trống")
    private BigDecimal discountValue;

    private BigDecimal maxDiscountAmount;
    private BigDecimal minOrderAmount;

    private String scope;   // "ALL" | "PRODUCTS"
    private String target;  // "PUBLIC" | "SPECIFIC"

    private Integer totalQuantity;
    private Integer maxUsagePerCustomer;

    private LocalDateTime startDate;
    private LocalDateTime endDate;

    private List<Long> productIds;   // Khi scope = PRODUCTS
    private List<Long> customerIds;  // Khi target = SPECIFIC
}
