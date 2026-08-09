package com.botshop.payment.repository;

import com.botshop.payment.entity.PaymentConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PaymentConfigRepository extends JpaRepository<PaymentConfig, Long> {
    Optional<PaymentConfig> findByIsDefaultTrue();
    Optional<PaymentConfig> findByWebhookProviderAndIsActiveTrue(String provider);
}


