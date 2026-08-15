package com.botshop.order.repository;

import com.botshop.order.entity.OrderItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@Repository
public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {
    java.util.List<OrderItem> findByOrderId(Long orderId);

    @Query("SELECT COALESCE(SUM(oi.quantity), 0) FROM OrderItem oi JOIN oi.order o WHERE oi.product.id = :productId AND o.status = 'PENDING'")
    Integer countPendingReservedQuantity(@Param("productId") Long productId);

    @Query("SELECT MIN(o.createdAt) FROM OrderItem oi JOIN oi.order o WHERE oi.product.id = :productId AND o.status = 'PENDING'")
    java.time.LocalDateTime findEarliestPendingCreatedAt(@Param("productId") Long productId);

    @Query("SELECT COUNT(oi) > 0 FROM OrderItem oi JOIN oi.order o WHERE oi.product.id = :productId AND o.status IN :statuses")
    boolean existsActiveOrdersByProductId(@Param("productId") Long productId, @Param("statuses") java.util.Collection<String> statuses);

    boolean existsByProductId(Long productId);
}


