package com.botshop.voucher.dto;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@Setter
public class VoucherUpdateRequest {

    private String description;
    private String discountType;
    private BigDecimal discountValue;
    private BigDecimal maxDiscountAmount;
    private BigDecimal minOrderAmount;

    private String scope;
    private String target;

    private Integer totalQuantity;
    private Integer maxUsagePerCustomer;

    private LocalDateTime startDate;
    private LocalDateTime endDate;

    private List<Long> productIds;
    private List<Long> customerIds;
}
