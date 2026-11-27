package com.botshop.wallet.repository;

import com.botshop.wallet.entity.Wallet;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Optional;

@Repository
public interface WalletRepository extends JpaRepository<Wallet, Long> {
    Optional<Wallet> findByCustomerTelegramId(Long telegramId);
    Optional<Wallet> findByCustomerId(Long customerId);

    @Query("SELECT COALESCE(SUM(w.balance), 0) FROM Wallet w")
    BigDecimal sumAllBalances();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM Wallet w WHERE w.customer.telegramId = :telegramId")
    Optional<Wallet> findByCustomerTelegramIdForUpdate(@Param("telegramId") Long telegramId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM Wallet w WHERE w.customer.id = :customerId")
    Optional<Wallet> findByCustomerIdForUpdate(@Param("customerId") Long customerId);
}
