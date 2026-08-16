package com.botshop.payment.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "payment_config")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String bankName;

    @Column(nullable = false)
    private String accountNumber;

    @Column(nullable = false)
    private String accountHolder;

    private String bankCode;

    @Column(nullable = false)
    private Boolean isActive = true;

    @Column(nullable = false)
    private Boolean isDefault = false;

    private String webhookProvider = "NONE"; // NONE, SEPAY, CASSO, PAY2S

    private String webhookSecret;

    private String webhookApiKey;

    private String providerBankAccId;

    @Column(nullable = false)
    private Integer paymentTimeoutMinutes = 15;

    @Builder.Default
    @Column(nullable = false)
    private String bankFeeType = "FIXED"; // FIXED, PERCENT

    @Builder.Default
    @Column(nullable = false, precision = 19, scale = 2)
    private java.math.BigDecimal bankFeeAmount = java.math.BigDecimal.ZERO;

    @Column(columnDefinition = "TEXT")
    private String guideContent;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;
}

