package com.botshop.crypto.repository;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UsdtPaymentConfigRepository extends JpaRepository<UsdtPaymentConfig, Long> {
    Optional<UsdtPaymentConfig> findFirstByOrderByIdAsc();
}
