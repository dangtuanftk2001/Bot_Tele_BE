package com.botshop.product.repository;

import com.botshop.category.entity.Category;
import com.botshop.product.entity.Product;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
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
    @Override
    @EntityGraph(attributePaths = {"category"})
    Optional<Product> findById(Long id);

    Optional<Product> findBySlug(String slug);
    boolean existsBySlug(String slug);
    boolean existsByCategoryId(Long categoryId);

    @EntityGraph(attributePaths = {"category"})
    List<Product> findByCategoryIdAndIsActiveTrue(Long categoryId);

    @EntityGraph(attributePaths = {"category"})
    List<Product> findByIsActiveTrue();

    @EntityGraph(attributePaths = {"category"})
    List<Product> findBySupplierId(Long supplierId);

    @EntityGraph(attributePaths = {"category"})
    Optional<Product> findBySupplierIdAndExternalProductId(Long supplierId, Long externalProductId);

    @EntityGraph(attributePaths = {"category"})
    Optional<Product> findBySupplierIdAndExternalVariantKey(Long supplierId, String externalVariantKey);

    @EntityGraph(attributePaths = {"category"})
    Optional<Product> findBySupplierIdAndExternalProductKey(Long supplierId, String externalProductKey);

    boolean existsBySupplierIdAndExternalProductId(Long supplierId, Long externalProductId);
    boolean existsBySupplierIdAndExternalVariantKey(Long supplierId, String externalVariantKey);
    boolean existsBySupplierIdAndExternalProductKey(Long supplierId, String externalProductKey);
    long countBySupplierIdAndExternalProductId(Long supplierId, Long externalProductId);
    long countBySupplierIdAndExternalVariantKey(Long supplierId, String externalVariantKey);
    long countBySupplierIdAndExternalProductKey(Long supplierId, String externalProductKey);

    long countBySupplierId(Long supplierId);
    long countBySupplierIdAndDeliveryModeIgnoreCase(Long supplierId, String deliveryMode);

    List<Product> findBySharedStockProductId(Long sharedStockProductId);
    boolean existsBySharedStockProductId(Long sharedStockProductId);
    List<Product> findByDeliveryModeIgnoreCase(String deliveryMode);

    long countByCategoryId(Long categoryId);

    /**
     * Tổng stock_count của từng danh mục, chỉ tính sản phẩm giao thủ công đang bán.
     *
     * Nhánh "p.deliveryMode IS NULL OR ..." soi đúng ProductService.getAvailableStock:
     * ở đó "AUTO".equalsIgnoreCase(null) trả false nên deliveryMode null được coi là MANUAL.
     * Nếu chỉ viết UPPER(p.deliveryMode) <> 'AUTO' thì UPPER(NULL) cho UNKNOWN và dòng bị
     * loại — hai đường đi sẽ lệch nhau. (Cột hiện đang NOT NULL, đây là để hai bên
     * tương đương bất kể ràng buộc cột đổi về sau.)
     *
     * Không bọc COALESCE: stock_count là NOT NULL và GROUP BY luôn có ít nhất một dòng
     * mỗi nhóm, nên SUM không bao giờ null.
     */
    @Query("""
        SELECT p.category.id, SUM(p.stockCount)
        FROM Product p
        WHERE p.isActive = true
          AND (p.deliveryMode IS NULL OR UPPER(p.deliveryMode) <> 'AUTO')
        GROUP BY p.category.id
    """)
    List<Object[]> sumManualStockGroupedByCategory();

    // Khóa dòng khi Admin sửa sản phẩm: tránh ghi đè stock_count cũ lên giá trị vừa bị
    // reserveManualStock/releaseManualStock cập nhật bởi giao dịch checkout/hoàn tiền đồng thời.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.id = :id")
    Optional<Product> findByIdForUpdate(@Param("id") Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Product p SET p.category = :newCategory WHERE p.category.id = :oldCategoryId")
    int bulkUpdateCategory(@Param("oldCategoryId") Long oldCategoryId, @Param("newCategory") Category newCategory);

    @Query("""
        SELECT COUNT(p)
        FROM Product p
        WHERE p.isActive = true
          AND (
              (UPPER(p.deliveryMode) = 'AUTO'
                  AND (SELECT COUNT(a) FROM Account a WHERE a.product.id = COALESCE(p.sharedStockProductId, p.id) AND a.status = 'AVAILABLE') <= :threshold)
              OR ((p.deliveryMode IS NULL OR UPPER(p.deliveryMode) <> 'AUTO')
                  AND COALESCE(p.stockCount, 0) <= :threshold)
          )
    """)
    long countActiveLowStockProducts(@Param("threshold") long threshold);

    @Modifying
    @Query("UPDATE Product p SET p.stockCount = p.stockCount - :quantity WHERE p.id = :productId AND p.stockCount >= :quantity")
    int reserveManualStock(@Param("productId") Long productId, @Param("quantity") int quantity);

    @Modifying
    @Query("UPDATE Product p SET p.stockCount = p.stockCount + :quantity WHERE p.id = :productId")
    int releaseManualStock(@Param("productId") Long productId, @Param("quantity") int quantity);
}
