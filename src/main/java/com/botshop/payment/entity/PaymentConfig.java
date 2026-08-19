package com.botshop.payment.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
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

    @Column(nullable = false, length = 100)
    private String bankName;

    @Column(nullable = false, length = 50)
    private String accountNumber;

    @Column(nullable = false, length = 100)
    private String accountHolder;

    @Column(length = 50)
    private String bankCode;

    @Builder.Default
    @Column(nullable = false)
    private Boolean isActive = true;

    @Builder.Default
    @Column(nullable = false)
    private Boolean isDefault = false;

    @Builder.Default
    @Column(nullable = false, length = 50)
    private String webhookProvider = "NONE"; // NONE, SEPAY, CASSO, PAY2S

    @Column(length = 255)
    private String webhookSecret;

    @Column(length = 255)
    private String webhookApiKey;

    @Column(length = 100)
    private String providerBankAccId;

    @Builder.Default
    @Column(nullable = false)
    private Integer paymentTimeoutMinutes = 15;

    @Builder.Default
    @Column(nullable = false, length = 20)
    private String bankFeeType = "FIXED"; // FIXED, PERCENT

    @Builder.Default
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal bankFeeAmount = BigDecimal.ZERO;

    @Column(columnDefinition = "TEXT")
    private String guideContent;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;
}
