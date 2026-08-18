package com.botshop.order.repository;

import com.botshop.order.entity.OrderItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {
    List<OrderItem> findByOrderId(Long orderId);
    List<OrderItem> findByOrderIdOrderByIdAsc(Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT oi FROM OrderItem oi WHERE oi.id = :id")
    Optional<OrderItem> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT oi FROM OrderItem oi WHERE oi.order.id = :orderId ORDER BY oi.id ASC")
    List<OrderItem> findByOrderIdOrderByIdAscForUpdate(@Param("orderId") Long orderId);

    @Query("SELECT COALESCE(SUM(oi.quantity), 0) FROM OrderItem oi JOIN oi.order o WHERE oi.product.id = :productId AND o.status = 'PENDING'")
    Integer countPendingReservedQuantity(@Param("productId") Long productId);

    @Query("SELECT MIN(o.createdAt) FROM OrderItem oi JOIN oi.order o WHERE oi.product.id = :productId AND o.status = 'PENDING'")
    java.time.LocalDateTime findEarliestPendingCreatedAt(@Param("productId") Long productId);

    @Query("SELECT COUNT(oi) > 0 FROM OrderItem oi JOIN oi.order o WHERE oi.product.id = :productId AND o.status IN :statuses")
    boolean existsActiveOrdersByProductId(@Param("productId") Long productId, @Param("statuses") java.util.Collection<String> statuses);

    boolean existsByProductId(Long productId);

    @Query("SELECT oi.product.id as productId, oi.product.name as productName, SUM(oi.quantity) as quantity, SUM(oi.subtotal) as revenue " +
           "FROM OrderItem oi JOIN oi.order o " +
           "WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses " +
           "GROUP BY oi.product.id, oi.product.name " +
           "ORDER BY SUM(oi.quantity) DESC")
    java.util.List<com.botshop.order.repository.projection.TopProductProjection> findTopSellingProducts(
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses,
            org.springframework.data.domain.Pageable pageable);
}


