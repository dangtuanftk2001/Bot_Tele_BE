package com.botshop.account.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import com.botshop.product.entity.Product;
import com.botshop.order.entity.OrderItem;
import com.botshop.account.converter.AccountDataJsonConverter;

@Entity
@Table(name = "account", uniqueConstraints = {
    @UniqueConstraint(name = "uk_account_product_fingerprint", columnNames = {"product_id", "credential_fingerprint"})
})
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

    @Convert(converter = AccountDataJsonConverter.class)
    @Column(nullable = false, columnDefinition = "json")
    private List<String> accountData;

    @Column(name = "credential_fingerprint", length = 64)
    private String credentialFingerprint;

    /** Giá vốn nhập kho riêng của tài khoản này (VNĐ). Nếu null sẽ rơi về product.costPrice khi bán. */
    @Column(name = "cost_price", precision = 19, scale = 2)
    private BigDecimal costPrice;

    @Column(nullable = false)
    private String status = "AVAILABLE"; // AVAILABLE, SOLD, RESERVED, QUARANTINED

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
