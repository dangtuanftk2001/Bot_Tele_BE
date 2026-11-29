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

    // Doanh thu thực thu của từng item sau khi đã trừ mã giảm giá / Flash Sale trên đơn hàng (khớp 100% với o.totalAmount),
    // đồng thời tách riêng các đơn miễn phí 0đ (o.totalAmount <= 0) khỏi doanh thu, giá vốn & lãi kinh doanh.
    @Query("SELECT oi.product.id as productId, oi.product.name as productName, SUM(oi.quantity) as quantity, " +
           "SUM(CASE " +
           "  WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount = oi.subtotal THEN o.totalAmount " +
           "  WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount > 0 THEN (oi.subtotal * o.totalAmount) / o.subtotalAmount " +
           "  WHEN oi.subtotal > COALESCE(o.discountAmount, 0) THEN (oi.subtotal - COALESCE(o.discountAmount, 0)) " +
           "  ELSE 0 END) as revenue, " +
           "COALESCE(SUM(COALESCE(oi.costTotal, " +
           "  CASE WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount = oi.subtotal THEN COALESCE(o.costTotal, o.supplierCostTotal, 0) ELSE 0 END)), 0) as cost " +
           "FROM OrderItem oi JOIN oi.order o " +
           "WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0 " +
           "GROUP BY oi.product.id, oi.product.name " +
           "ORDER BY SUM(oi.quantity) DESC")
    java.util.List<com.botshop.order.repository.projection.TopProductProjection> findTopSellingProducts(
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses,
            org.springframework.data.domain.Pageable pageable);

    @Query("SELECT oi.product.id as productId, oi.product.name as productName, SUM(oi.quantity) as quantity, " +
           "SUM(CASE " +
           "  WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount = oi.subtotal THEN o.totalAmount " +
           "  WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount > 0 THEN (oi.subtotal * o.totalAmount) / o.subtotalAmount " +
           "  WHEN oi.subtotal > COALESCE(o.discountAmount, 0) THEN (oi.subtotal - COALESCE(o.discountAmount, 0)) " +
           "  ELSE 0 END) as revenue, " +
           "COALESCE(SUM(COALESCE(oi.costTotal, " +
           "  CASE WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount = oi.subtotal THEN COALESCE(o.costTotal, o.supplierCostTotal, 0) ELSE 0 END)), 0) as cost " +
           "FROM OrderItem oi JOIN oi.order o " +
           "WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0 " +
           "GROUP BY oi.product.id, oi.product.name " +
           "ORDER BY SUM(CASE " +
           "  WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount = oi.subtotal THEN o.totalAmount " +
           "  WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount > 0 THEN (oi.subtotal * o.totalAmount) / o.subtotalAmount " +
           "  WHEN oi.subtotal > COALESCE(o.discountAmount, 0) THEN (oi.subtotal - COALESCE(o.discountAmount, 0)) " +
           "  ELSE 0 END) DESC")
    java.util.List<com.botshop.order.repository.projection.TopProductProjection> findProductRevenueBreakdown(
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses,
            org.springframework.data.domain.Pageable pageable);

    @Query("SELECT COALESCE(SUM(oi.quantity), 0) FROM OrderItem oi JOIN oi.order o " +
           "WHERE oi.product.id = :productId AND o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0")
    Long sumQuantitySoldByProductBetween(
            @Param("productId") Long productId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(CASE " +
           "  WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount = oi.subtotal THEN o.totalAmount " +
           "  WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount > 0 THEN (oi.subtotal * o.totalAmount) / o.subtotalAmount " +
           "  WHEN oi.subtotal > COALESCE(o.discountAmount, 0) THEN (oi.subtotal - COALESCE(o.discountAmount, 0)) " +
           "  ELSE 0 END), 0) FROM OrderItem oi JOIN oi.order o " +
           "WHERE oi.product.id = :productId AND o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0")
    java.math.BigDecimal sumRevenueByProductBetween(
            @Param("productId") Long productId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(COALESCE(oi.costTotal, " +
           "  CASE WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount = oi.subtotal THEN COALESCE(o.costTotal, o.supplierCostTotal, 0) ELSE 0 END)), 0) " +
           "FROM OrderItem oi JOIN oi.order o " +
           "WHERE oi.product.id = :productId AND o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0")
    java.math.BigDecimal sumCostByProductBetween(
            @Param("productId") Long productId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);

    @Query("SELECT COUNT(DISTINCT o.id) FROM OrderItem oi JOIN oi.order o " +
           "WHERE oi.product.id = :productId AND o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0")
    Long countOrdersByProductBetween(
            @Param("productId") Long productId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);

    // ---- Thống kê tách riêng cho đơn miễn phí 0đ (Voucher 100%) ----
    @Query("SELECT COALESCE(SUM(oi.quantity), 0) FROM OrderItem oi JOIN oi.order o " +
           "WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND COALESCE(o.totalAmount, 0) <= 0")
    Long sumFreeQuantityBetween(
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(oi.quantity), 0) FROM OrderItem oi JOIN oi.order o " +
           "WHERE oi.product.id = :productId AND o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND COALESCE(o.totalAmount, 0) <= 0")
    Long sumFreeQuantityByProductBetween(
            @Param("productId") Long productId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);

    @Query("SELECT COUNT(DISTINCT o.id) FROM OrderItem oi JOIN oi.order o " +
           "WHERE oi.product.id = :productId AND o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND COALESCE(o.totalAmount, 0) <= 0")
    Long countFreeOrdersByProductBetween(
            @Param("productId") Long productId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(COALESCE(oi.costTotal, " +
           "  CASE WHEN o.subtotalAmount IS NOT NULL AND o.subtotalAmount = oi.subtotal THEN COALESCE(o.costTotal, o.supplierCostTotal, 0) ELSE 0 END)), 0) " +
           "FROM OrderItem oi JOIN oi.order o " +
           "WHERE oi.product.id = :productId AND o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND COALESCE(o.totalAmount, 0) <= 0")
    java.math.BigDecimal sumFreeCostByProductBetween(
            @Param("productId") Long productId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);

    @Query(value = "SELECT DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%H:00') AS bucketKey, " +
                   "COALESCE(SUM(CASE " +
                   "  WHEN o.subtotal_amount IS NOT NULL AND o.subtotal_amount = oi.subtotal THEN o.total_amount " +
                   "  WHEN o.subtotal_amount IS NOT NULL AND o.subtotal_amount > 0 THEN ROUND((oi.subtotal * o.total_amount) / o.subtotal_amount, 2) " +
                   "  WHEN oi.subtotal > COALESCE(o.discount_amount, 0) THEN (oi.subtotal - COALESCE(o.discount_amount, 0)) " +
                   "  ELSE 0 END), 0) AS revenue, " +
                   "COALESCE(SUM(COALESCE(oi.cost_total, " +
                   "  CASE WHEN o.subtotal_amount IS NOT NULL AND o.subtotal_amount = oi.subtotal THEN COALESCE(o.cost_total, o.supplier_cost_total, 0) ELSE 0 END)), 0) AS cost, " +
                   "COALESCE(SUM(oi.quantity), 0) AS orderCount " +
                   "FROM order_item oi JOIN order_table o ON oi.order_id = o.id " +
                   "WHERE oi.product_id = :productId AND o.created_at >= :start AND o.created_at < :end AND o.status IN (:statuses) AND o.total_amount > 0 " +
                   "GROUP BY DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%H:00') " +
                   "ORDER BY bucketKey", nativeQuery = true)
    java.util.List<com.botshop.order.repository.projection.TimelineBucketProjection> aggregateHourlyTimelineByProduct(
            @Param("productId") Long productId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);

    @Query(value = "SELECT DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%Y-%m-%d') AS bucketKey, " +
                   "COALESCE(SUM(CASE " +
                   "  WHEN o.subtotal_amount IS NOT NULL AND o.subtotal_amount = oi.subtotal THEN o.total_amount " +
                   "  WHEN o.subtotal_amount IS NOT NULL AND o.subtotal_amount > 0 THEN ROUND((oi.subtotal * o.total_amount) / o.subtotal_amount, 2) " +
                   "  WHEN oi.subtotal > COALESCE(o.discount_amount, 0) THEN (oi.subtotal - COALESCE(o.discount_amount, 0)) " +
                   "  ELSE 0 END), 0) AS revenue, " +
                   "COALESCE(SUM(COALESCE(oi.cost_total, " +
                   "  CASE WHEN o.subtotal_amount IS NOT NULL AND o.subtotal_amount = oi.subtotal THEN COALESCE(o.cost_total, o.supplier_cost_total, 0) ELSE 0 END)), 0) AS cost, " +
                   "COALESCE(SUM(oi.quantity), 0) AS orderCount " +
                   "FROM order_item oi JOIN order_table o ON oi.order_id = o.id " +
                   "WHERE oi.product_id = :productId AND o.created_at >= :start AND o.created_at < :end AND o.status IN (:statuses) AND o.total_amount > 0 " +
                   "GROUP BY DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%Y-%m-%d') " +
                   "ORDER BY bucketKey", nativeQuery = true)
    java.util.List<com.botshop.order.repository.projection.TimelineBucketProjection> aggregateDailyTimelineByProduct(
            @Param("productId") Long productId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);

    @Query(value = "SELECT DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%Y-%m') AS bucketKey, " +
                   "COALESCE(SUM(CASE " +
                   "  WHEN o.subtotal_amount IS NOT NULL AND o.subtotal_amount = oi.subtotal THEN o.total_amount " +
                   "  WHEN o.subtotal_amount IS NOT NULL AND o.subtotal_amount > 0 THEN ROUND((oi.subtotal * o.total_amount) / o.subtotal_amount, 2) " +
                   "  WHEN oi.subtotal > COALESCE(o.discount_amount, 0) THEN (oi.subtotal - COALESCE(o.discount_amount, 0)) " +
                   "  ELSE 0 END), 0) AS revenue, " +
                   "COALESCE(SUM(COALESCE(oi.cost_total, " +
                   "  CASE WHEN o.subtotal_amount IS NOT NULL AND o.subtotal_amount = oi.subtotal THEN COALESCE(o.cost_total, o.supplier_cost_total, 0) ELSE 0 END)), 0) AS cost, " +
                   "COALESCE(SUM(oi.quantity), 0) AS orderCount " +
                   "FROM order_item oi JOIN order_table o ON oi.order_id = o.id " +
                   "WHERE oi.product_id = :productId AND o.created_at >= :start AND o.created_at < :end AND o.status IN (:statuses) AND o.total_amount > 0 " +
                   "GROUP BY DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%Y-%m') " +
                   "ORDER BY bucketKey", nativeQuery = true)
    java.util.List<com.botshop.order.repository.projection.TimelineBucketProjection> aggregateMonthlyTimelineByProduct(
            @Param("productId") Long productId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("statuses") java.util.Collection<String> statuses);
}


