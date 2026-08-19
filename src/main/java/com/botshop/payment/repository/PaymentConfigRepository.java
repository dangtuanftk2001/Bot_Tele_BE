package com.botshop.payment.repository;

import com.botshop.payment.entity.PaymentConfig;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PaymentConfigRepository extends JpaRepository<PaymentConfig, Long> {
    Optional<PaymentConfig> findByIsDefaultTrue();
    Optional<PaymentConfig> findByWebhookProviderAndIsActiveTrue(String provider);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PaymentConfig p WHERE p.isDefault = true")
    Optional<PaymentConfig> findDefaultForUpdate();
}
