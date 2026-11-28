package com.botshop.supplier.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Lưu tồn kho lần đồng bộ trước của từng sản phẩm bên nguồn API (kể cả sản phẩm shop CHƯA bán)
 * để phát hiện hàng mới / về thêm hàng gửi về Group 2 mà không bị spam lặp khi restart server.
 */
@Entity
@Table(name = "supplier_remote_stock_snapshot")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SupplierRemoteStockSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "supplier_id", nullable = false)
    private Long supplierId;

    @Column(name = "remote_key", nullable = false, length = 160)
    private String remoteKey;

    @Column(name = "product_name", nullable = false, length = 255)
    private String productName;

    @Builder.Default
    @Column(name = "last_stock", nullable = false)
    private Integer lastStock = 0;

    @Column(name = "last_price_vnd", precision = 19, scale = 2)
    private BigDecimal lastPriceVnd;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
