package com.botshop.crypto.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "usdt_incoming_tx_inbox")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UsdtIncomingTx {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, unique = true, length = 180)
    private String eventId;

    @Column(name = "raw_tx_hash", nullable = false, length = 128)
    private String rawTxHash;

    @Column(name = "network", nullable = false, length = 20)
    private String network;

    @Column(name = "amount_usdt", nullable = false, precision = 36, scale = 18)
    private BigDecimal amountUsdt;

    @Column(name = "tx_timestamp", nullable = false)
    private LocalDateTime txTimestamp;

    @Column(name = "block_number")
    private Long blockNumber;

    @Column(name = "payer_note", length = 255)
    private String payerNote;

    /** NEW | PROCESSING | SETTLED | REVIEW_REQUIRED | FAILED */
    @Builder.Default
    @Column(name = "status", nullable = false, length = 32)
    private String status = "NEW";

    @Column(name = "matched_request_id")
    private Long matchedRequestId;

    @Column(name = "matched_order_code", length = 64)
    private String matchedOrderCode;

    @Builder.Default
    @Column(name = "retry_count", nullable = false)
    private Integer retryCount = 0;

    @Builder.Default
    @Column(name = "next_attempt_at", nullable = false)
    private LocalDateTime nextAttemptAt = LocalDateTime.now();

    @Column(name = "locked_until")
    private LocalDateTime lockedUntil;

    @Column(name = "lock_token", length = 100)
    private String lockToken;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
