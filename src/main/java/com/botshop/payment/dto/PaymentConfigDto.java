package com.botshop.payment.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;
import com.botshop.payment.entity.PaymentConfig;
import java.time.LocalDateTime;

@Getter
@Setter
@Builder
public class PaymentConfigDto {
    private Long id;
    private String bankName;
    private String accountNumber;
    private String accountHolder;
    private String bankCode;
    private Boolean isActive;
    private Boolean isDefault;
    private String webhookProvider;
    private String webhookSecret;
    private String webhookApiKey;
    private String providerBankAccId;
    private Integer paymentTimeoutMinutes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static PaymentConfigDto fromEntity(PaymentConfig entity) {
        if (entity == null) return null;
        return PaymentConfigDto.builder()
                .id(entity.getId())
                .bankName(entity.getBankName())
                .accountNumber(entity.getAccountNumber())
                .accountHolder(entity.getAccountHolder())
                .bankCode(entity.getBankCode())
                .isActive(entity.getIsActive())
                .isDefault(entity.getIsDefault())
                .webhookProvider(entity.getWebhookProvider())
                .webhookSecret(entity.getWebhookSecret())
                .webhookApiKey(entity.getWebhookApiKey())
                .providerBankAccId(entity.getProviderBankAccId())
                .paymentTimeoutMinutes(entity.getPaymentTimeoutMinutes())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }
}
