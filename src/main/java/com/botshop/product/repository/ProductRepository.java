package com.botshop.product.repository;

import com.botshop.category.entity.Category;
import com.botshop.product.entity.Product;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long>, JpaSpecificationExecutor<Product> {
    Optional<Product> findBySlug(String slug);
    boolean existsBySlug(String slug);
    boolean existsByCategoryId(Long categoryId);
    List<Product> findByCategoryIdAndIsActiveTrue(Long categoryId);
    List<Product> findByIsActiveTrue();

    long countByCategoryId(Long categoryId);

    // Khóa dòng khi Admin sửa sản phẩm: tránh ghi đè stock_count cũ lên giá trị vừa bị
    // reserveManualStock/releaseManualStock cập nhật bởi giao dịch checkout/hoàn tiền đồng thời.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.id = :id")
    Optional<Product> findByIdForUpdate(@Param("id") Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Product p SET p.category = :newCategory WHERE p.category.id = :oldCategoryId")
    int bulkUpdateCategory(@Param("oldCategoryId") Long oldCategoryId, @Param("newCategory") Category newCategory);

    @Modifying
    @Query("UPDATE Product p SET p.stockCount = p.stockCount - :quantity WHERE p.id = :productId AND p.stockCount >= :quantity")
    int reserveManualStock(@Param("productId") Long productId, @Param("quantity") int quantity);

    @Modifying
    @Query("UPDATE Product p SET p.stockCount = p.stockCount + :quantity WHERE p.id = :productId")
    int releaseManualStock(@Param("productId") Long productId, @Param("quantity") int quantity);
}
