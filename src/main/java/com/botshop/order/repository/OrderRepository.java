package com.botshop.order.repository;

import com.botshop.order.entity.OrderTable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderRepository extends JpaRepository<OrderTable, Long>, JpaSpecificationExecutor<OrderTable> {
    Optional<OrderTable> findByOrderCode(String orderCode);
    Optional<OrderTable> findByCheckoutRequestId(String checkoutRequestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OrderTable o WHERE o.orderCode = :orderCode")
    Optional<OrderTable> findByOrderCodeForUpdate(@Param("orderCode") String orderCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OrderTable o WHERE o.id = :id")
    Optional<OrderTable> findByIdForUpdate(@Param("id") Long id);

    List<OrderTable> findByStatus(String status);
    List<OrderTable> findByStatusAndCreatedAtBefore(String status, LocalDateTime cutoffTime);
    List<OrderTable> findByCustomerTelegramIdOrderByCreatedAtDesc(Long telegramId);
    
    long countByStatus(String status);
    
    @Query("SELECT COALESCE(SUM(o.totalAmount),0) FROM OrderTable o WHERE o.status = 'COMPLETED'")
    BigDecimal sumTotalRevenue();
    
    long countByCreatedAtAfter(LocalDateTime dateTime);
    
    @Query("SELECT COALESCE(SUM(o.totalAmount),0) FROM OrderTable o WHERE o.status = 'COMPLETED' AND o.createdAt >= :since")
    BigDecimal sumRevenueAfter(@Param("since") LocalDateTime since);
}
