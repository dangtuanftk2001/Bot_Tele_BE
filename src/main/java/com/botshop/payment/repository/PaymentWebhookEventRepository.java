package com.botshop.payment.repository;

import com.botshop.payment.entity.PaymentWebhookEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEvent, Long> {
    boolean existsByProviderAndProviderTransactionId(String provider, String providerTransactionId);
    boolean existsByResolvedBy(String resolvedBy);
    long countByStatusIn(Collection<String> statuses);
    List<PaymentWebhookEvent> findTop5ByStatusInOrderByCreatedAtDesc(Collection<String> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM PaymentWebhookEvent e WHERE e.id = :id")
    Optional<PaymentWebhookEvent> findByIdForUpdate(@Param("id") Long id);
}
