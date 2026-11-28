package com.botshop.voucher.dto;

import com.botshop.voucher.entity.Voucher;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VoucherDto {
    private Long id;
    private String code;
    private String description;
    private String discountType;
    private BigDecimal discountValue;
    private BigDecimal maxDiscountAmount;
    private BigDecimal minOrderAmount;
    private String scope;
    private String target;
    private Integer totalQuantity;
    private Integer usedCount;
    private Integer maxUsagePerCustomer;
    private LocalDateTime startDate;
    private LocalDateTime endDate;
    private Boolean isActive;
    private Boolean autoApply;
    private Boolean isDeleted;
    private LocalDateTime deletedAt;
    private LocalDateTime createdAt;

    // Danh sách ID sản phẩm áp dụng (khi scope = PRODUCTS)
    private List<Long> productIds;
    // Danh sách ID khách hàng chỉ định (khi target = SPECIFIC)
    private List<Long> customerIds;

    public static VoucherDto fromEntity(Voucher entity) {
        return VoucherDto.builder()
                .id(entity.getId())
                .code(entity.getCode())
                .description(entity.getDescription())
                .discountType(entity.getDiscountType())
                .discountValue(entity.getDiscountValue())
                .maxDiscountAmount(entity.getMaxDiscountAmount())
                .minOrderAmount(entity.getMinOrderAmount())
                .scope(entity.getScope())
                .target(entity.getTarget())
                .totalQuantity(entity.getTotalQuantity())
                .usedCount(entity.getUsedCount())
                .maxUsagePerCustomer(entity.getMaxUsagePerCustomer())
                .startDate(entity.getStartDate())
                .endDate(entity.getEndDate())
                .isActive(entity.getIsActive())
                .autoApply(Boolean.TRUE.equals(entity.getAutoApply()))
                .isDeleted(entity.getIsDeleted())
                .deletedAt(entity.getDeletedAt())
                .createdAt(entity.getCreatedAt())
                .productIds(entity.getApplicableProducts() != null
                        ? entity.getApplicableProducts().stream()
                            .map(p -> p.getId())
                            .collect(Collectors.toList())
                        : List.of())
                .customerIds(entity.getTargetCustomers() != null
                        ? entity.getTargetCustomers().stream()
                            .map(c -> c.getId())
                            .collect(Collectors.toList())
                        : List.of())
                .build();
    }
}
