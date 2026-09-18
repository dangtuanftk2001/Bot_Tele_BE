package com.botshop.order.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import java.time.LocalDateTime;

@Entity
@Table(name = "delivery_outbox")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DeliveryOutbox {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "customer_telegram_id", nullable = false)
    private Long customerTelegramId;

    @Column(name = "credential_content", nullable = false, columnDefinition = "TEXT")
    private String credentialContent;

    @Column(nullable = false, length = 30)
    @Builder.Default
    private String status = "PENDING"; // PENDING, PROCESSING, SENT, FAILED, SENT_REVIEW_REQUIRED

    @Column(name = "retry_count", nullable = false)
    @Builder.Default
    private Integer retryCount = 0;

    @Column(name = "next_attempt_at", nullable = false)
    @Builder.Default
    private LocalDateTime nextAttemptAt = LocalDateTime.now();

    @Column(name = "locked_until")
    private LocalDateTime lockedUntil;

    @Column(name = "lock_token", length = 100)
    private String lockToken;

    @Column(name = "telegram_message_id")
    private Long telegramMessageId;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    // Từng có lần gửi lỗi mạng/timeout: Telegram có thể đã giao credential dù không trả messageId.
    // Chỉ bật, không tắt; chặn hoàn 100% khi outbox FAILED.
    @Column(name = "delivery_uncertain", nullable = false)
    @Builder.Default
    private Boolean deliveryUncertain = false;

    @Column(name = "delivery_uncertain_at")
    private LocalDateTime deliveryUncertainAt;

    // SEND_TIMEOUT_OR_5XX | LOCK_EXPIRED_WHILE_PROCESSING (xem DeliveryUncertainReason)
    @Column(name = "delivery_uncertain_reason", length = 100)
    private String deliveryUncertainReason;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
