package com.botshop.account.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

import com.botshop.product.entity.Product;
import com.botshop.user.User;

@Entity
@Table(name = "account_import_log")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AccountImportLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false)
    private String source; // EXCEL, TEXT

    private String fileName;

    // @Builder.Default: thiếu nó builder để null -> vi phạm NOT NULL, import Excel lỗi ngay lần save đầu
    @Builder.Default
    @Column(nullable = false)
    private Integer totalRows = 0;

    @Builder.Default
    @Column(nullable = false)
    private Integer successCount = 0;

    @Builder.Default
    @Column(nullable = false)
    private Integer errorCount = 0;

    @Column(columnDefinition = "TEXT")
    private String errorDetails; // JSON

    @Column(nullable = false)
    private String status; // PROCESSING, COMPLETED, FAILED

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false)
    private User createdBy;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;
}

