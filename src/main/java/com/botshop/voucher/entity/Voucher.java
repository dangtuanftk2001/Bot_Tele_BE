package com.botshop.voucher.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

import com.botshop.product.entity.Product;
import com.botshop.customer.entity.TelegramCustomer;

@Entity
@Table(name = "voucher")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Voucher {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 100)
    private String code;

    private String description;

    @Column(nullable = false, length = 10)
    private String discountType; // "PERCENT" | "FIXED"

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal discountValue;

    @Column(precision = 19, scale = 2)
    private BigDecimal maxDiscountAmount;

    @Builder.Default
    @Column(precision = 19, scale = 2)
    private BigDecimal minOrderAmount = BigDecimal.ZERO;

    @Builder.Default
    @Column(nullable = false, length = 20)
    private String scope = "ALL"; // "ALL" | "PRODUCTS"

    @Builder.Default
    @Column(nullable = false, length = 20)
    private String target = "PUBLIC"; // "PUBLIC" | "SPECIFIC"

    private Integer totalQuantity; // NULL = vô hạn

    @Builder.Default
    @Column(nullable = false)
    private Integer usedCount = 0;

    @Builder.Default
    @Column(nullable = false)
    private Integer maxUsagePerCustomer = 1;

    private LocalDateTime startDate;
    private LocalDateTime endDate;

    @Builder.Default
    @Column(nullable = false)
    private Boolean isActive = true;

    /**
     * true = Flash Sale tự động áp dụng khi khách bấm Mua ngay trong khung giờ hiệu lực (không cần gõ mã).
     */
    @Builder.Default
    @Column(name = "auto_apply", nullable = false)
    private Boolean autoApply = false;

    @Builder.Default
    @Column(nullable = false)
    private Boolean isDeleted = false;

    private LocalDateTime deletedAt;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "voucher_product",
            joinColumns = @JoinColumn(name = "voucher_id"),
            inverseJoinColumns = @JoinColumn(name = "product_id"))
    @Builder.Default
    private Set<Product> applicableProducts = new HashSet<>();

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "voucher_customer",
            joinColumns = @JoinColumn(name = "voucher_id"),
            inverseJoinColumns = @JoinColumn(name = "customer_id"))
    @Builder.Default
    private Set<TelegramCustomer> targetCustomers = new HashSet<>();
}
