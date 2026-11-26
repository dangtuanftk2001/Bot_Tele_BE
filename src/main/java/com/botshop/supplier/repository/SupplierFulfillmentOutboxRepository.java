package com.botshop.supplier.repository;

import com.botshop.supplier.entity.SupplierFulfillmentOutbox;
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
public interface SupplierFulfillmentOutboxRepository extends JpaRepository<SupplierFulfillmentOutbox, Long> {

    Optional<SupplierFulfillmentOutbox> findByOrderId(Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM SupplierFulfillmentOutbox o WHERE o.id = :id")
    Optional<SupplierFulfillmentOutbox> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM SupplierFulfillmentOutbox o WHERE o.orderId = :orderId")
    Optional<SupplierFulfillmentOutbox> findByOrderIdForUpdate(@Param("orderId") Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT o FROM SupplierFulfillmentOutbox o
        WHERE (o.status IN ('PENDING', 'POLLING') AND o.nextAttemptAt <= :now)
           OR (o.status = 'PROCESSING' AND o.lockedUntil < :now)
        ORDER BY o.id ASC
    """)
    List<SupplierFulfillmentOutbox> findClaimableForUpdate(@Param("now") LocalDateTime now, Pageable pageable);
}
