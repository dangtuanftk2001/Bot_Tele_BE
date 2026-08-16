package com.botshop.payment.service;

import com.botshop.payment.dto.PaymentConfigDto;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class PaymentConfigService {
    private final PaymentConfigRepository repository;

    public PaymentConfigService(PaymentConfigRepository repository) {
        this.repository = repository;
    }

    public List<PaymentConfigDto> getAllConfigs() {
        return repository.findAll().stream()
                .map(PaymentConfigDto::fromEntity)
                .collect(Collectors.toList());
    }

    @Transactional
    public PaymentConfigDto createConfig(PaymentConfig config) {
        PaymentConfig target;
        if (config.getId() != null) {
            target = repository.findById(config.getId()).orElse(config);
        } else {
            target = repository.findByIsDefaultTrue().orElse(config);
        }

        // Cập nhật các trường thông tin
        if (config.getBankName() != null) target.setBankName(config.getBankName());
        if (config.getAccountNumber() != null) target.setAccountNumber(config.getAccountNumber());
        if (config.getAccountHolder() != null) target.setAccountHolder(config.getAccountHolder());
        if (config.getBankCode() != null) target.setBankCode(config.getBankCode());
        if (config.getIsActive() != null) target.setIsActive(config.getIsActive());
        if (config.getIsDefault() != null) target.setIsDefault(config.getIsDefault());
        if (config.getWebhookProvider() != null) target.setWebhookProvider(config.getWebhookProvider());
        if (config.getWebhookSecret() != null) target.setWebhookSecret(config.getWebhookSecret());
        if (config.getProviderBankAccId() != null) target.setProviderBankAccId(config.getProviderBankAccId());
        if (config.getPaymentTimeoutMinutes() != null) target.setPaymentTimeoutMinutes(config.getPaymentTimeoutMinutes());
        if (config.getBankFeeType() != null) target.setBankFeeType(config.getBankFeeType());
        if (config.getBankFeeAmount() != null) target.setBankFeeAmount(config.getBankFeeAmount());
        if (config.getGuideContent() != null) target.setGuideContent(config.getGuideContent());

        // Chỉ cập nhật webhookApiKey nếu admin thực sự nhập giá trị mới (không bị null/rỗng ghi đè)
        if (config.getWebhookApiKey() != null && !config.getWebhookApiKey().trim().isEmpty()) {
            target.setWebhookApiKey(config.getWebhookApiKey().trim());
        }

        if (target.getIsActive() == null) target.setIsActive(true);
        if (target.getIsDefault() == null) target.setIsDefault(false);
        if (target.getPaymentTimeoutMinutes() == null) target.setPaymentTimeoutMinutes(15);
        if (target.getWebhookProvider() == null) target.setWebhookProvider("NONE");
        if (target.getBankFeeType() == null || target.getBankFeeType().isEmpty()) target.setBankFeeType("FIXED");
        if (target.getBankFeeAmount() == null) target.setBankFeeAmount(BigDecimal.ZERO);

        if (Boolean.TRUE.equals(target.getIsDefault()) && Boolean.TRUE.equals(target.getIsActive())) {
            repository.findByIsDefaultTrue().ifPresent(c -> {
                if (!c.getId().equals(target.getId())) {
                    c.setIsDefault(false);
                    repository.save(c);
                }
            });
        }
        return PaymentConfigDto.fromEntity(repository.save(target));
    }
}
