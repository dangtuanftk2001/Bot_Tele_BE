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

    private String imageUrl;

    /** ID custom emoji dùng làm icon của nút sản phẩm trên bot (Bot API 9.4). */
    @Column(name = "icon_custom_emoji_id", length = 64)
    private String iconCustomEmojiId;

    @Column(nullable = false)
    private Boolean isActive = true;

    @Column(nullable = false)
    private String deliveryMode = "AUTO"; // AUTO, MANUAL

    @Column(nullable = false)
    private Integer stockCount = 0;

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

