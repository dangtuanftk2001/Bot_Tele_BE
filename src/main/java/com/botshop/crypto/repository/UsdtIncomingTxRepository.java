package com.botshop.crypto.repository;

import com.botshop.crypto.entity.UsdtIncomingTx;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface UsdtIncomingTxRepository extends JpaRepository<UsdtIncomingTx, Long> {

    boolean existsByEventId(String eventId);

    boolean existsByStatusIn(java.util.Collection<String> statuses);

    Optional<UsdtIncomingTx> findByEventId(String eventId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM UsdtIncomingTx i WHERE i.id = :id")
    Optional<UsdtIncomingTx> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT i FROM UsdtIncomingTx i
            WHERE (i.status = 'NEW' AND i.nextAttemptAt <= :now)
               OR (i.status = 'PROCESSING' AND (i.lockedUntil IS NULL OR i.lockedUntil < :now))
            ORDER BY i.txTimestamp ASC, i.id ASC
            """)
    List<UsdtIncomingTx> findClaimableForUpdate(@Param("now") LocalDateTime now, Pageable pageable);
}
