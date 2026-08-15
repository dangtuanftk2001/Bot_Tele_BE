package com.botshop.order.repository;

import com.botshop.order.entity.DeliveryOutbox;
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
public interface DeliveryOutboxRepository extends JpaRepository<DeliveryOutbox, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT o FROM DeliveryOutbox o
        WHERE (o.status = 'PENDING' AND o.nextAttemptAt <= :now)
           OR (o.status = 'PROCESSING' AND o.lockedUntil < :now)
        ORDER BY o.id ASC
    """)
    List<DeliveryOutbox> findClaimableForUpdate(@Param("now") LocalDateTime now, Pageable pageable);

    Optional<DeliveryOutbox> findByOrderId(Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DeliveryOutbox o WHERE o.id = :id")
    Optional<DeliveryOutbox> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DeliveryOutbox o WHERE o.orderId = :orderId")
    Optional<DeliveryOutbox> findByOrderIdForUpdate(@Param("orderId") Long orderId);
}
