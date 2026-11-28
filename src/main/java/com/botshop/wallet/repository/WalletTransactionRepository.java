package com.botshop.wallet.repository;

import com.botshop.wallet.entity.WalletTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface WalletTransactionRepository extends JpaRepository<WalletTransaction, Long> {
    List<WalletTransaction> findByWalletIdOrderByCreatedAtDesc(Long walletId);
    Optional<WalletTransaction> findByReferenceCode(String referenceCode);
    Optional<WalletTransaction> findFirstByReferenceCodeAndTypeOrderByIdAsc(String referenceCode, String type);
    Optional<WalletTransaction> findByIdempotencyKey(String idempotencyKey);

    @Query("SELECT wt.type, COUNT(wt), COALESCE(SUM(ABS(wt.amount)), 0) " +
           "FROM WalletTransaction wt " +
           "WHERE wt.createdAt >= :start AND wt.createdAt < :end " +
           "AND wt.type IN ('DEPOSIT', 'PURCHASE', 'REFUND', 'ADMIN_ADJUST_ADD', 'ADMIN_ADJUST_SUB') " +
           "GROUP BY wt.type")
    List<Object[]> summarizeByTypeBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);
}
