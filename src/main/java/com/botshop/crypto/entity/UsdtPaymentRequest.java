package com.botshop.crypto.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "usdt_payment_request")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UsdtPaymentRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "request_code", nullable = false, unique = true, length = 64)
    private String requestCode;

    /** DEPOSIT | ORDER */
    @Column(name = "purpose", nullable = false, length = 20)
    private String purpose;

    @Column(name = "order_code", length = 64)
    private String orderCode;

    @Column(name = "customer_telegram_id", nullable = false)
    private Long customerTelegramId;

    /** BEP20 | TRC20 | BINANCE */
    @Column(name = "network", nullable = false, length = 20)
    private String network;

    @Column(name = "wallet_address", nullable = false, length = 128)
    private String walletAddress;

    @Column(name = "vnd_amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal vndAmount;

    @Column(name = "exchange_rate_vnd", nullable = false, precision = 19, scale = 2)
    private BigDecimal exchangeRateVnd;

    @Column(name = "base_usdt_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal baseUsdtAmount;

    @Column(name = "expected_usdt_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal expectedUsdtAmount;

    @Column(name = "received_usdt_amount", precision = 36, scale = 18)
    private BigDecimal receivedUsdtAmount;

    /** PENDING | PAID | EXPIRED | CANCELLED | UNDERPAID | LATE_CREDITED | MANUALLY_CONFIRMED | REVIEW_REQUIRED */
    @Builder.Default
    @Column(name = "status", nullable = false, length = 20)
    private String status = "PENDING";

    @Column(name = "pending_unique_key", unique = true, length = 100)
    private String pendingUniqueKey;

    @Column(name = "tx_hash", unique = true, length = 180)
    private String txHash;

    @Column(name = "admin_note", columnDefinition = "TEXT")
    private String adminNote;

    @Column(name = "telegram_message_id")
    private Integer telegramMessageId;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    public void syncPendingUniqueKey() {
        if ("PENDING".equals(status) && network != null && expectedUsdtAmount != null) {
            this.pendingUniqueKey = network.trim().toUpperCase(java.util.Locale.ROOT)
                    + ":" + expectedUsdtAmount.setScale(4, java.math.RoundingMode.HALF_UP).toPlainString();
        } else {
            this.pendingUniqueKey = null;
        }
    }
}
