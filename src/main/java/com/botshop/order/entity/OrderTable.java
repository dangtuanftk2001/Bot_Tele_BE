package com.botshop.order.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import com.botshop.customer.entity.TelegramCustomer;

@Entity
@Table(name = "order_table")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class OrderTable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String orderCode;

    @Column(name = "checkout_request_id", unique = true)
    private String checkoutRequestId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id", nullable = true)
    private TelegramCustomer customer;

    private Long customerTelegramId;
    private String customerUsername;
    private String customerFullName;

    private BigDecimal subtotalAmount;

    @Builder.Default
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal feeAmount = BigDecimal.ZERO;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal totalAmount;

    @Column(nullable = false)
    private String status = "PENDING"; // PENDING, PAID, COMPLETED, CANCELLED, REFUNDED

    @Column(nullable = false)
    private String deliveryMode = "AUTO";

    private String paymentMethod; // WALLET, BANK_TRANSFER

    @Column(name = "telegram_message_id")
    private Integer telegramMessageId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "delivery_source", length = 20)
    private com.botshop.order.enums.DeliverySource deliverySource;

    @Column(name = "manual_delivery_content", columnDefinition = "TEXT")
    private String manualDeliveryContent;

    @Column(name = "manually_delivered_by", length = 100)
    private String manuallyDeliveredBy;

    @Column(name = "manually_delivered_at")
    private LocalDateTime manuallyDeliveredAt;

    @Column(columnDefinition = "TEXT")
    private String adminNote;

    // Admin duyệt tay "đã nhận tiền": webhook cùng mã đơn đến sau phải đi đối soát, không tự cộng ví
    @Builder.Default
    @Column(name = "payment_confirmed_manually", nullable = false)
    private Boolean paymentConfirmedManually = false;

    // Mã GD ngân hàng Admin đối chiếu khi duyệt tay (unique: một biên lai chỉ duyệt được một đơn)
    @Column(name = "manual_payment_ref", length = 100, unique = true)
    private String manualPaymentRef;

    private Long voucherId;

    @Column(length = 50)
    private String voucherCode;

    @Builder.Default
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal discountAmount = BigDecimal.ZERO;

    /** STANDARD | BUFF_TOKEN | QUANGTRUC_RENEW */
    @Builder.Default
    @Column(name = "order_type", nullable = false, length = 30)
    private String orderType = "STANDARD";

    @Column(name = "buff_orders_text", columnDefinition = "TEXT")
    private String buffOrdersText;

    @Column(name = "buff_total_billions")
    private Integer buffTotalBillions;

    @Column(name = "invite_emails", columnDefinition = "TEXT")
    private String inviteEmails;

    @Column(name = "renew_target_order_ref", length = 64)
    private String renewTargetOrderRef;

    @Column(name = "renew_months")
    private Integer renewMonths;

    @Column(name = "expected_supplier_cost", precision = 19, scale = 2)
    private BigDecimal expectedSupplierCost;

    @Column(name = "supplier_cost_total", precision = 19, scale = 2)
    private BigDecimal supplierCostTotal;

    @Column(name = "cost_total", precision = 19, scale = 2)
    private BigDecimal costTotal;

    @Column(name = "external_order_ref", length = 100)
    private String externalOrderRef;

    /** Mốc cảnh báo sắp hết hạn đã gửi tới Group 4 (3D, 1D, EXPIRED). */
    @Column(name = "renewal_notified_stage", length = 32)
    private String renewalNotifiedStage;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;
    
    @com.fasterxml.jackson.annotation.JsonIgnore
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL)
    private List<OrderItem> items;
}

