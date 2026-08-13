package com.botshop.wallet.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;
import com.botshop.customer.dto.TelegramCustomerDto;
import com.botshop.wallet.entity.Wallet;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Getter
@Setter
@Builder
public class WalletDto {
    private Long id;
    private TelegramCustomerDto customer;
    private BigDecimal balance;
    private Boolean isActive;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static WalletDto fromEntity(Wallet entity) {
        if (entity == null) return null;
        return WalletDto.builder()
                .id(entity.getId())
                .customer(TelegramCustomerDto.fromEntity(entity.getCustomer()))
                .balance(entity.getBalance())
                .isActive(entity.getIsActive())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }
}
