package com.botshop.order.repository;

import com.botshop.order.entity.OrderTable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface OrderRepository extends JpaRepository<OrderTable, Long>, JpaSpecificationExecutor<OrderTable> {
    Optional<OrderTable> findByOrderCode(String orderCode);
    java.util.List<OrderTable> findByStatus(String status);
    java.util.List<OrderTable> findByStatusAndCreatedAtBefore(String status, java.time.LocalDateTime cutoffTime);
    java.util.List<OrderTable> findByCustomerTelegramIdOrderByCreatedAtDesc(Long telegramId);
    
    long countByStatus(String status);
    
    @org.springframework.data.jpa.repository.Query("SELECT COALESCE(SUM(o.totalAmount),0) FROM OrderTable o WHERE o.status = 'COMPLETED'") 
    java.math.BigDecimal sumTotalRevenue();
    
    long countByCreatedAtAfter(java.time.LocalDateTime dateTime);
    
    @org.springframework.data.jpa.repository.Query("SELECT COALESCE(SUM(o.totalAmount),0) FROM OrderTable o WHERE o.status = 'COMPLETED' AND o.createdAt >= :since") 
    java.math.BigDecimal sumRevenueAfter(@org.springframework.data.repository.query.Param("since") java.time.LocalDateTime since);
}


