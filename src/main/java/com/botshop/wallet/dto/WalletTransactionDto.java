package com.botshop.wallet.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import com.botshop.wallet.entity.WalletTransaction;

@Getter
@Setter
@Builder
public class WalletTransactionDto {
    private Long id;
    private String type; // DEPOSIT, PURCHASE, REFUND, ADMIN_ADJUST, DEPOSIT_REQUEST
    private BigDecimal amount;
    private BigDecimal balanceBefore;
    private BigDecimal balanceAfter;
    private String referenceCode;
    private String orderCode;
    private String description;
    private LocalDateTime createdAt;

    public static WalletTransactionDto fromEntity(WalletTransaction entity) {
        if (entity == null) return null;
        return WalletTransactionDto.builder()
                .id(entity.getId())
                .type(entity.getType())
                .amount(entity.getAmount())
                .balanceBefore(entity.getBalanceBefore())
                .balanceAfter(entity.getBalanceAfter())
                .referenceCode(entity.getReferenceCode())
                .orderCode(entity.getOrder() != null ? entity.getOrder().getOrderCode() : null)
                .description(entity.getDescription())
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
