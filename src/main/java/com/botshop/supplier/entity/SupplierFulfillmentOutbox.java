package com.botshop.supplier.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "supplier_fulfillment_outbox")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SupplierFulfillmentOutbox {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, unique = true)
    private Long orderId;

    @Column(name = "supplier_id", nullable = false)
    private Long supplierId;

    /** BUY_PRODUCT | BUFF_TOKEN */
    @Column(name = "fulfillment_type", nullable = false, length = 30)
    private String fulfillmentType;

    /** PENDING | PROCESSING | POLLING | SUCCEEDED | REFUNDED | REVIEW_REQUIRED */
    @Builder.Default
    @Column(nullable = false, length = 30)
    private String status = "PENDING";

    @Column(name = "expected_max_cost_vnd", nullable = false, precision = 19, scale = 2)
    private BigDecimal expectedMaxCostVnd;

    @Column(name = "sold_total_vnd", nullable = false, precision = 19, scale = 2)
    private BigDecimal soldTotalVnd;

    @Column(name = "external_order_ref", length = 100)
    private String externalOrderRef;

    @Column(name = "actual_cost_vnd", precision = 19, scale = 2)
    private BigDecimal actualCostVnd;

    @Column(name = "raw_response", columnDefinition = "TEXT")
    private String rawResponse;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Builder.Default
    @Column(name = "attempt_count", nullable = false)
    private Integer attemptCount = 0;

    @Builder.Default
    @Column(name = "next_attempt_at", nullable = false)
    private LocalDateTime nextAttemptAt = LocalDateTime.now();

    @Column(name = "locked_until")
    private LocalDateTime lockedUntil;

    @Column(name = "lock_token", length = 100)
    private String lockToken;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
