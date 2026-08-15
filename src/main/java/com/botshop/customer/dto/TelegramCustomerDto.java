package com.botshop.customer.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;
import com.botshop.customer.entity.TelegramCustomer;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Getter
@Setter
@Builder
public class TelegramCustomerDto {
    private Long id;
    private Long telegramId;
    private String username;
    private String firstName;
    private String lastName;
    private Integer totalOrders;
    private BigDecimal totalSpent;
    private BigDecimal walletBalance;
    private LocalDateTime firstSeen;
    private LocalDateTime lastSeen;
    private Boolean isDeleted;
    private LocalDateTime deletedAt;

    public static TelegramCustomerDto fromEntity(TelegramCustomer entity) {
        return fromEntity(entity, null);
    }

    public static TelegramCustomerDto fromEntity(TelegramCustomer entity, BigDecimal walletBalance) {
        if (entity == null) return null;
        return TelegramCustomerDto.builder()
                .id(entity.getId())
                .telegramId(entity.getTelegramId())
                .username(entity.getUsername())
                .firstName(entity.getFirstName())
                .lastName(entity.getLastName())
                .totalOrders(entity.getTotalOrders())
                .totalSpent(entity.getTotalSpent())
                .walletBalance(walletBalance != null ? walletBalance : BigDecimal.ZERO)
                .firstSeen(entity.getFirstSeen())
                .lastSeen(entity.getLastSeen())
                .isDeleted(entity.getIsDeleted())
                .deletedAt(entity.getDeletedAt())
                .build();
    }
}
