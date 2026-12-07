package com.botshop.product.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.botshop.category.entity.Category;

@Entity
@Table(name = "product")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, unique = true)
    private String slug;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal price;

    /** Giá vốn mặc định cho hàng kho nhà (AUTO / MANUAL), tính theo VNĐ / đơn vị. */
    @Column(name = "cost_price", precision = 19, scale = 2)
    private BigDecimal costPrice;

    private String imageUrl;

    /** ID custom emoji dùng làm icon của nút sản phẩm trên bot (Bot API 9.4). */
    @Column(name = "icon_custom_emoji_id", length = 64)
    private String iconCustomEmojiId;

    @Column(nullable = false)
    private Boolean isActive = true;

    @Column(nullable = false)
    private String deliveryMode = "AUTO"; // AUTO, MANUAL, EXTERNAL_API

    @Column(nullable = false)
    private Integer stockCount = 0;

    /**
     * ID của sản phẩm AUTO gốc nếu sản phẩm này dùng chung kho tài khoản với sản phẩm khác.
     * Null = dùng kho tài khoản riêng của chính sản phẩm này.
     */
    @Column(name = "shared_stock_product_id")
    private Long sharedStockProductId;

    public Long resolveWarehouseProductId() {
        return sharedStockProductId != null ? sharedStockProductId : id;
    }

    @Column(name = "supplier_id")
    private Long supplierId;

    @Column(name = "external_product_id")
    private Long externalProductId;

    @Column(name = "external_product_key", length = 128)
    private String externalProductKey;

    @Column(name = "external_variant_key", length = 128)
    private String externalVariantKey;

    public String resolveExternalProductKey() {
        if (externalProductKey != null && !externalProductKey.isBlank()) {
            return externalProductKey.trim();
        }
        return externalProductId != null ? String.valueOf(externalProductId) : null;
    }

    /** INHERIT_SUPPLIER | FIXED | MARKUP_FIXED | MARKUP_PERCENT */
    @Builder.Default
    @Column(name = "pricing_mode", nullable = false, length = 30)
    private String pricingMode = "INHERIT_SUPPLIER";

    @Column(name = "markup_value", precision = 19, scale = 2)
    private BigDecimal markupValue;

    @Column(name = "min_profit", precision = 19, scale = 2)
    private BigDecimal minProfit;

    @Column(name = "supplier_cost_price", precision = 19, scale = 2)
    private BigDecimal supplierCostPrice;

    @Column(name = "supplier_discount_threshold")
    private Integer supplierDiscountThreshold;

    @Column(name = "supplier_discount_price", precision = 19, scale = 2)
    private BigDecimal supplierDiscountPrice;

    @Column(name = "last_stock_synced_at")
    private LocalDateTime lastStockSyncedAt;

    @Column(name = "last_restock_notified_at")
    private LocalDateTime lastRestockNotifiedAt;

    /** Thời hạn sử dụng gói (tính theo ngày) dùng cho Group 4 nhắc gia hạn. Null = tự nhận diện từ tên SP. */
    @Column(name = "duration_days")
    private Integer durationDays;

    @Column(name = "account_format")
    private String accountFormat = "Tài khoản|Mật khẩu";

    @Column(name = "display_type")
    private String displayType = "MULTI_LINE";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "json")
    private Map<String, String> attributes = new HashMap<>();

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;
}

