package com.botshop.wallet.repository;

import com.botshop.wallet.entity.WalletTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface WalletTransactionRepository extends JpaRepository<WalletTransaction, Long> {
    List<WalletTransaction> findByWalletIdOrderByCreatedAtDesc(Long walletId);
    Optional<WalletTransaction> findByReferenceCode(String referenceCode);
    Optional<WalletTransaction> findFirstByReferenceCodeAndTypeOrderByIdAsc(String referenceCode, String type);
    Optional<WalletTransaction> findByIdempotencyKey(String idempotencyKey);
    boolean existsByReferenceCode(String referenceCode);
}
