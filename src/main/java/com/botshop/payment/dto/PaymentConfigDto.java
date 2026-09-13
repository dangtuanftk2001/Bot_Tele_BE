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
    private Boolean isWebhookApiKeyConfigured;
    private Boolean isWebhookSecretConfigured;
    private String providerBankAccId;
    private Integer paymentTimeoutMinutes;
    private String bankFeeType;
    private java.math.BigDecimal bankFeeAmount;
    private Integer maxPendingOrdersPerCustomer;
    private String guideContent;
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
                .isWebhookApiKeyConfigured(entity.getWebhookApiKey() != null && !entity.getWebhookApiKey().trim().isEmpty())
                .isWebhookSecretConfigured(entity.getWebhookSecret() != null && !entity.getWebhookSecret().trim().isEmpty())
                .providerBankAccId(entity.getProviderBankAccId())
                .paymentTimeoutMinutes(entity.getPaymentTimeoutMinutes())
                .bankFeeType(entity.getBankFeeType())
                .bankFeeAmount(entity.getBankFeeAmount())
                .maxPendingOrdersPerCustomer(entity.getMaxPendingOrdersPerCustomer())
                .guideContent(entity.getGuideContent())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }
}
