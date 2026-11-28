package com.botshop.supplier.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * Lưu thông tin ghế/slot (ChatGPT Business) đã giao thành công qua nguồn mời email (QuangTruc)
 * để khách có thể bấm chọn gia hạn 1/3/6 tháng trực tiếp trên Bot (chống IDOR).
 */
@Entity
@Table(name = "supplier_seat")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SupplierSeat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "supplier_id", nullable = false)
    private Long supplierId;

    @Column(name = "product_id")
    private Long productId;

    @Column(name = "local_order_id")
    private Long localOrderId;

    @Column(name = "customer_telegram_id", nullable = false)
    private Long customerTelegramId;

    @Column(nullable = false, length = 255)
    private String email;

    @Column(name = "remote_order_id", nullable = false, length = 64)
    private String remoteOrderId;

    @Builder.Default
    @Column(nullable = false, length = 32)
    private String status = "active";

    @Column(name = "expires_at", length = 64)
    private String expiresAt;

    /** Mốc cảnh báo sắp hết hạn đã gửi tới Group 4 (3D, 1D, EXPIRED). */
    @Column(name = "last_expiry_notified_stage", length = 32)
    private String lastExpiryNotifiedStage;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
