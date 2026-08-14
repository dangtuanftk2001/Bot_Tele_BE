package com.botshop.payment.service;

import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.stream.Collectors;
import com.botshop.payment.dto.PaymentConfigDto;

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

    public PaymentConfigDto createConfig(PaymentConfig config) {
        if (config.getIsActive() == null)
            config.setIsActive(true);
        if (config.getIsDefault() == null)
            config.setIsDefault(false);
        if (config.getPaymentTimeoutMinutes() == null)
            config.setPaymentTimeoutMinutes(15);
        if (config.getWebhookProvider() == null)
            config.setWebhookProvider("NONE");
        if (config.getBankFeeType() == null || config.getBankFeeType().isEmpty())
            config.setBankFeeType("FIXED");
        if (config.getBankFeeAmount() == null)
            config.setBankFeeAmount(java.math.BigDecimal.ZERO);

        if (config.getIsDefault() && config.getIsActive()) {
            repository.findByIsDefaultTrue().ifPresent(c -> {
                c.setIsDefault(false);
                repository.save(c);
            });
        }
        return PaymentConfigDto.fromEntity(repository.save(config));
    }
}
