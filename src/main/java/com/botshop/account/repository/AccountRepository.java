package com.botshop.account.repository;

import com.botshop.account.entity.Account;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

@Repository
public interface AccountRepository extends JpaRepository<Account, Long>, JpaSpecificationExecutor<Account> {
    List<Account> findByProductIdAndStatus(Long productId, String status);
    List<Account> findTop10ByProductIdAndStatusOrderByIdAsc(Long productId, String status);
    List<Account> findByOrderItemId(Long orderItemId);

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


