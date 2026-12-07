package com.botshop.account.repository;

import com.botshop.account.entity.Account;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface AccountRepository extends JpaRepository<Account, Long>, JpaSpecificationExecutor<Account> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id IN :ids ORDER BY a.id ASC")
    List<Account> findAllByIdsForUpdate(@Param("ids") Collection<Long> ids);

    @Query("""
        SELECT a FROM Account a 
        WHERE a.product.id = :productId AND a.status = :status 
        ORDER BY a.id ASC
    """)
    Page<Account> findPageByProductIdAndStatus(
        @Param("productId") Long productId, 
        @Param("status") String status, 
        Pageable pageable
    );
    List<Account> findByProductIdAndStatus(Long productId, String status);
    long countByProductIdAndStatus(Long productId, String status);
    long countByStatus(String status);

    /**
     * Tổng account AVAILABLE của từng danh mục, chỉ tính sản phẩm AUTO đang bán.
     * Gom một lần cho cả menu thay vì gọi countByProductIdAndStatus theo từng sản phẩm (N+1).
     * Dùng p.category.id (đọc thẳng cột FK, không phát sinh JOIN sang bảng category).
     */
    @Query("""
        SELECT p.category.id, COUNT(a)
        FROM Account a, Product p
        WHERE a.product.id = COALESCE(p.sharedStockProductId, p.id)
          AND a.status = :status
          AND p.isActive = true
          AND UPPER(p.deliveryMode) = 'AUTO'
        GROUP BY p.category.id
    """)
    List<Object[]> countAvailableGroupedByCategory(@Param("status") String status);
    List<Account> findTop10ByProductIdAndStatusOrderByIdAsc(Long productId, String status);
    List<Account> findByOrderItemId(Long orderItemId);

    boolean existsByProductId(Long productId);
    boolean existsByProductIdAndCredentialFingerprint(Long productId, String credentialFingerprint);
    Optional<Account> findFirstByProductIdAndCredentialFingerprint(Long productId, String credentialFingerprint);

    @Query("""
        SELECT a.credentialFingerprint
        FROM Account a
        WHERE a.product.id = :productId
          AND a.credentialFingerprint IN :fingerprints
    """)
    List<String> findExistingFingerprints(
            @Param("productId") Long productId,
            @Param("fingerprints") Collection<String> fingerprints);

    List<Account> findTop500ByIdGreaterThanOrderByIdAsc(Long id);

    @Query("SELECT a FROM Account a WHERE a.orderItem.id = :orderItemId AND a.status = :status")
    List<Account> findByOrderItemIdAndStatus(@Param("orderItemId") Long orderItemId, @Param("status") String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.orderItem.id = :orderItemId AND a.status = 'RESERVED' ORDER BY a.id ASC")
    List<Account> findReservedByOrderItemIdForUpdate(@Param("orderItemId") Long orderItemId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.orderItem.id = :orderItemId AND a.status = :status ORDER BY a.id ASC")
    List<Account> findByOrderItemIdAndStatusForUpdate(@Param("orderItemId") Long orderItemId, @Param("status") String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.orderItem.id = :orderItemId ORDER BY a.id ASC")
    List<Account> findByOrderItemIdForUpdate(@Param("orderItemId") Long orderItemId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.product.id = :productId AND a.status = :status ORDER BY a.id ASC")
    List<Account> findByProductIdAndStatusOrderByIdAscForUpdate(
            @Param("productId") Long productId,
            @Param("status") String status,
            Pageable pageable);

    @Query("SELECT a FROM Account a WHERE a.product.id = :productId AND a.status = :status ORDER BY a.id ASC")
    List<Account> findByProductIdAndStatusOrderByIdAsc(
            @Param("productId") Long productId, 
            @Param("status") String status, 
            Pageable pageable);

    default List<Account> findByProductIdAndStatusOrderByIdAsc(Long productId, String status, int limit) {
        return findByProductIdAndStatusOrderByIdAsc(productId, status, 
                org.springframework.data.domain.PageRequest.of(0, limit));
    }
}
