package com.botshop.crypto.repository;

import com.botshop.crypto.entity.UsdtPaymentRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface UsdtPaymentRequestRepository extends JpaRepository<UsdtPaymentRequest, Long> {

    boolean existsByStatus(String status);

    boolean existsByTxHash(String txHash);

    List<UsdtPaymentRequest> findByStatusOrderByCreatedAtAsc(String status);

    List<UsdtPaymentRequest> findByStatusAndNetworkOrderByCreatedAtAsc(String status, String network);

    @Query("""
            SELECT r FROM UsdtPaymentRequest r
            WHERE r.network = :network
              AND (r.status = 'PENDING'
                   OR (r.status IN :recoveryStatuses AND r.expiresAt >= :cutoff AND (r.txHash IS NULL OR r.txHash = '')))
            ORDER BY r.createdAt ASC
            """)
    List<UsdtPaymentRequest> findMatchCandidatesForNetwork(
            @Param("network") String network,
            @Param("recoveryStatuses") Collection<String> recoveryStatuses,
            @Param("cutoff") LocalDateTime cutoff,
            Pageable pageable);

    List<UsdtPaymentRequest> findByStatusAndExpiresAtBefore(String status, LocalDateTime now);

    /**
     * Tổng hợp nhu cầu quét theo từng mạng trong duy nhất 1 câu truy vấn DB:
     * row = [network, pendingCount, recentExpiredWithoutTxCount, earliestPendingCreatedAt].
     */
    @Query("""
            SELECT r.network,
                   SUM(CASE WHEN r.status = 'PENDING' THEN 1 ELSE 0 END),
                   SUM(CASE WHEN r.status = 'EXPIRED' AND r.expiresAt >= :recoveryCutoff AND (r.txHash IS NULL OR r.txHash = '') THEN 1 ELSE 0 END),
                   MIN(CASE WHEN r.status = 'PENDING' THEN r.createdAt ELSE null END)
            FROM UsdtPaymentRequest r
            WHERE r.status = 'PENDING'
               OR (r.status = 'EXPIRED' AND r.expiresAt >= :recoveryCutoff AND (r.txHash IS NULL OR r.txHash = ''))
            GROUP BY r.network
            """)
    List<Object[]> summarizeNetworkPollingDemand(@Param("recoveryCutoff") LocalDateTime recoveryCutoff);

    List<UsdtPaymentRequest> findByStatusAndExpiresAtAfterOrderByCreatedAtAsc(String status, LocalDateTime cutoff);

    List<UsdtPaymentRequest> findByNetworkAndStatusInAndCreatedAtAfter(String network, List<String> statuses, LocalDateTime cutoff);

    Optional<UsdtPaymentRequest> findByOrderCode(String orderCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM UsdtPaymentRequest r WHERE r.orderCode = :orderCode")
    Optional<UsdtPaymentRequest> findByOrderCodeForUpdate(@Param("orderCode") String orderCode);

    Optional<UsdtPaymentRequest> findByRequestCode(String requestCode);

    long countByCustomerTelegramIdAndStatusAndPurpose(Long customerTelegramId, String status, String purpose);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM UsdtPaymentRequest r WHERE r.id = :id")
    Optional<UsdtPaymentRequest> findByIdForUpdate(@Param("id") Long id);
}
