package com.botshop.wallet.repository;

import com.botshop.wallet.entity.Wallet;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface WalletRepository extends JpaRepository<Wallet, Long> {
    Optional<Wallet> findByCustomerTelegramId(Long telegramId);
    Optional<Wallet> findByCustomerId(Long customerId);
}


