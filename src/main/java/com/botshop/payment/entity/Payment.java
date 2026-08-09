package com.botshop.payment.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.botshop.order.entity.OrderTable;

@Entity
@Table(name = "payment")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", nullable = false)
    private OrderTable order;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_config_id")
    private PaymentConfig paymentConfig;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false)
    private String method; // BANK_TRANSFER, WALLET

    @Column(nullable = false)
    private String status = "PENDING"; // PENDING, CONFIRMED, FAILED, EXPIRED

    private String transactionRef;

    private String bankCode;

    @Column(columnDefinition = "TEXT")
    private String qrData;

    private LocalDateTime expiredAt;

    private LocalDateTime confirmedAt;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;
}

