package com.botshop.order.repository;

import com.botshop.order.entity.OrderTable;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import com.botshop.order.repository.projection.OrderTimeRecordProjection;
import com.botshop.order.repository.projection.PaymentMethodProjection;
import com.botshop.order.repository.projection.TimelineBucketProjection;

@Repository
public interface OrderRepository extends JpaRepository<OrderTable, Long>, JpaSpecificationExecutor<OrderTable> {
    Optional<OrderTable> findByOrderCode(String orderCode);
    Optional<OrderTable> findByCheckoutRequestId(String checkoutRequestId);
    boolean existsByManualPaymentRef(String manualPaymentRef);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OrderTable o WHERE o.orderCode = :orderCode")
    Optional<OrderTable> findByOrderCodeForUpdate(@Param("orderCode") String orderCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OrderTable o WHERE o.id = :id")
    Optional<OrderTable> findByIdForUpdate(@Param("id") Long id);

    List<OrderTable> findByStatus(String status);
    List<OrderTable> findByStatusAndCreatedAtBefore(String status, LocalDateTime cutoffTime);
    List<OrderTable> findByCustomerTelegramIdOrderByCreatedAtDesc(Long telegramId);
    List<OrderTable> findTop15ByStatusInOrderByCreatedAtDesc(Collection<String> statuses);

    @Query("SELECT DISTINCT o FROM OrderTable o LEFT JOIN FETCH o.items i LEFT JOIN FETCH i.product p LEFT JOIN FETCH o.customer c " +
           "WHERE o.status = 'COMPLETED' AND o.createdAt >= :since")
    List<OrderTable> findCompletedOrdersCreatedSince(@Param("since") LocalDateTime since);

    @Query(value = "SELECT o FROM OrderTable o LEFT JOIN o.customer c " +
                   "WHERE (o.customerTelegramId = :telegramId OR c.telegramId = :telegramId) AND o.status NOT IN :excludedStatuses " +
                   "ORDER BY o.createdAt DESC",
           countQuery = "SELECT COUNT(o) FROM OrderTable o LEFT JOIN o.customer c " +
                   "WHERE (o.customerTelegramId = :telegramId OR c.telegramId = :telegramId) AND o.status NOT IN :excludedStatuses")
    Page<OrderTable> findHistoryByTelegramId(@Param("telegramId") Long telegramId,
                                             @Param("excludedStatuses") Collection<String> excludedStatuses,
                                             Pageable pageable);
    
    long countByStatus(String status);
    long countByStatusIn(Collection<String> statuses);
    long countByVoucherIdAndStatus(Long voucherId, String status);
    long countByCustomerTelegramIdAndStatus(Long customerTelegramId, String status);
    long countByVoucherIdAndCustomerTelegramIdAndStatus(Long voucherId, Long customerTelegramId, String status);
    boolean existsByManuallyDeliveredBy(String manuallyDeliveredBy);
    
    @Query("SELECT COALESCE(SUM(o.totalAmount),0) FROM OrderTable o WHERE o.status = 'COMPLETED'")
    BigDecimal sumTotalRevenue();
    
    long countByCreatedAtAfter(LocalDateTime dateTime);
    
    @Query("SELECT COALESCE(SUM(o.totalAmount),0) FROM OrderTable o WHERE o.status = 'COMPLETED' AND o.createdAt >= :since")
    BigDecimal sumRevenueAfter(@Param("since") LocalDateTime since);

    @Query("SELECT COALESCE(SUM(o.totalAmount), 0) FROM OrderTable o WHERE o.status IN :statuses AND o.totalAmount > 0")
    BigDecimal sumRevenueByStatuses(@Param("statuses") Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(o.totalAmount), 0) FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0")
    BigDecimal sumRevenueBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(COALESCE(o.costTotal, o.supplierCostTotal, 0)), 0) FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0")
    BigDecimal sumCostBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(COALESCE(o.discountAmount, 0)), 0) FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0")
    BigDecimal sumDiscountBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query("SELECT COUNT(o) FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0 AND o.costTotal IS NULL AND o.supplierCostTotal IS NULL")
    Long countPaidOrdersMissingCostBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query("SELECT COUNT(o) FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0")
    Long countPaidOrdersBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query("SELECT COUNT(o) FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.totalAmount > 0")
    Long countCreatedOrdersBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT COUNT(o) FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND COALESCE(o.totalAmount, 0) <= 0")
    Long countFreeOrdersBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(COALESCE(o.costTotal, o.supplierCostTotal, 0)), 0) FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND COALESCE(o.totalAmount, 0) <= 0")
    BigDecimal sumFreeOrderCostBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(COALESCE(o.subtotalAmount, 0)), 0) FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND COALESCE(o.totalAmount, 0) <= 0")
    BigDecimal sumFreeOrderOriginalValueBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query("SELECT o.createdAt as createdAt, o.totalAmount as totalAmount FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0")
    List<OrderTimeRecordProjection> findPaidOrdersInPeriod(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query("SELECT o.paymentMethod as paymentMethod, COUNT(o) as orderCount, COALESCE(SUM(o.totalAmount), 0) as revenue FROM OrderTable o WHERE o.createdAt >= :start AND o.createdAt < :end AND o.status IN :statuses AND o.totalAmount > 0 GROUP BY o.paymentMethod")
    List<PaymentMethodProjection> findPaymentMethodStatsBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query(value = "SELECT DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%H:00') AS bucketKey, " +
                   "COALESCE(SUM(o.total_amount), 0) AS revenue, " +
                   "COALESCE(SUM(COALESCE(o.cost_total, o.supplier_cost_total, 0)), 0) AS cost, " +
                   "COUNT(o.id) AS orderCount " +
                   "FROM order_table o " +
                   "WHERE o.created_at >= :start AND o.created_at < :end AND o.status IN (:statuses) AND o.total_amount > 0 " +
                   "GROUP BY DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%H:00') " +
                   "ORDER BY bucketKey", nativeQuery = true)
    List<TimelineBucketProjection> aggregateHourlyTimeline(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query(value = "SELECT DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%Y-%m-%d') AS bucketKey, " +
                   "COALESCE(SUM(o.total_amount), 0) AS revenue, " +
                   "COALESCE(SUM(COALESCE(o.cost_total, o.supplier_cost_total, 0)), 0) AS cost, " +
                   "COUNT(o.id) AS orderCount " +
                   "FROM order_table o " +
                   "WHERE o.created_at >= :start AND o.created_at < :end AND o.status IN (:statuses) AND o.total_amount > 0 " +
                   "GROUP BY DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%Y-%m-%d') " +
                   "ORDER BY bucketKey", nativeQuery = true)
    List<TimelineBucketProjection> aggregateDailyTimeline(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);

    @Query(value = "SELECT DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%Y-%m') AS bucketKey, " +
                   "COALESCE(SUM(o.total_amount), 0) AS revenue, " +
                   "COALESCE(SUM(COALESCE(o.cost_total, o.supplier_cost_total, 0)), 0) AS cost, " +
                   "COUNT(o.id) AS orderCount " +
                   "FROM order_table o " +
                   "WHERE o.created_at >= :start AND o.created_at < :end AND o.status IN (:statuses) AND o.total_amount > 0 " +
                   "GROUP BY DATE_FORMAT(DATE_ADD(o.created_at, INTERVAL 7 HOUR), '%Y-%m') " +
                   "ORDER BY bucketKey", nativeQuery = true)
    List<TimelineBucketProjection> aggregateMonthlyTimeline(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, @Param("statuses") Collection<String> statuses);
}
