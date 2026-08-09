package com.botshop.account.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

import com.botshop.product.entity.Product;
import com.botshop.order.entity.OrderItem;

@Entity
@Table(name = "account")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String accountData;

    @Column(nullable = false)
    private String status = "AVAILABLE"; // AVAILABLE, SOLD, RESERVED

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_item_id")
    private OrderItem orderItem;

    private String importSource = "MANUAL"; // MANUAL, EXCEL, TEXT

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "import_log_id")
    private AccountImportLog importLog;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    private LocalDateTime soldAt;
}

