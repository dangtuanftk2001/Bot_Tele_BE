package com.botshop.crypto.repository;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UsdtPaymentConfigRepository extends JpaRepository<UsdtPaymentConfig, Long> {
    Optional<UsdtPaymentConfig> findFirstByOrderByIdAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM UsdtPaymentConfig c ORDER BY c.id ASC")
    Optional<UsdtPaymentConfig> findFirstForUpdate();
}
