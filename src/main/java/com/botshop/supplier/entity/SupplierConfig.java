package com.botshop.supplier.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "supplier_config")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SupplierConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Builder.Default
    @Column(nullable = false, length = 100)
    private String name = "TunVnMMO API";

    @Builder.Default
    @Column(name = "provider_type", nullable = false, length = 50)
    private String providerType = "TUNVNMMO";

    @Builder.Default
    @Column(name = "base_url", nullable = false, length = 255)
    private String baseUrl = "https://tunvnmmo.duckdns.org";

    @Column(name = "api_key_encrypted", length = 1100)
    private String apiKeyEncrypted;

    @Builder.Default
    @Column(name = "is_active", nullable = false)
    private Boolean isActive = false;

    @Builder.Default
    @Column(name = "timeout_ms", nullable = false)
    private Integer timeoutMs = 15000;

    @Builder.Default
    @Column(name = "sync_interval_seconds", nullable = false)
    private Integer syncIntervalSeconds = 60;

    /** Tự động phát sóng thông báo hàng mới về tới khách khi sản phẩm API tăng tồn kho */
    @Builder.Default
    @Column(name = "restock_broadcast_enabled", nullable = false)
    private Boolean restockBroadcastEnabled = true;

    /** Thời gian giãn cách tối thiểu (phút) giữa 2 lần phát sóng hàng về cho cùng 1 sản phẩm */
    @Builder.Default
    @Column(name = "restock_cooldown_minutes", nullable = false)
    private Integer restockCooldownMinutes = 30;

    /** Mẫu tin nhắn phát sóng hàng mới về tùy chỉnh. NULL = dùng mẫu mặc định của BroadcastService. */
    @Column(name = "restock_broadcast_template", columnDefinition = "TEXT")
    private String restockBroadcastTemplate;

    /** BLOCK_ON_ANY_INCREASE | BLOCK_ON_LOSS */
    @Builder.Default
    @Column(name = "price_increase_guard", nullable = false, length = 30)
    private String priceIncreaseGuard = "BLOCK_ON_ANY_INCREASE";

    /** MARKUP_PERCENT | MARKUP_FIXED | FIXED */
    @Builder.Default
    @Column(name = "default_pricing_mode", nullable = false, length = 30)
    private String defaultPricingMode = "MARKUP_PERCENT";

    @Builder.Default
    @Column(name = "default_markup_value", nullable = false, precision = 19, scale = 2)
    private BigDecimal defaultMarkupValue = new BigDecimal("20.00");

    @Builder.Default
    @Column(name = "default_min_profit", nullable = false, precision = 19, scale = 2)
    private BigDecimal defaultMinProfit = new BigDecimal("3000.00");

    @Builder.Default
    @Column(name = "rounding_step", nullable = false)
    private Integer roundingStep = 1000;

    @Builder.Default
    @Column(name = "low_balance_threshold_vnd", nullable = false, precision = 19, scale = 2)
    private BigDecimal lowBalanceThresholdVnd = new BigDecimal("200000.00");

    @Column(name = "last_balance_vnd", precision = 19, scale = 2)
    private BigDecimal lastBalanceVnd;

    @Column(name = "last_balance_usdt", precision = 19, scale = 4)
    private BigDecimal lastBalanceUsdt;

    @Column(name = "last_usdt_vnd_rate", precision = 19, scale = 2)
    private BigDecimal lastUsdtVndRate;

    @Column(name = "last_remote_username", length = 100)
    private String lastRemoteUsername;

    @Column(name = "last_balance_checked_at")
    private LocalDateTime lastBalanceCheckedAt;

    @Column(name = "low_balance_alerted_at")
    private LocalDateTime lowBalanceAlertedAt;

    @Builder.Default
    @Column(name = "buff_enabled", nullable = false)
    private Boolean buffEnabled = false;

    /** NULL = tự động hiển thị trong danh mục có tên/slug chứa "muse" */
    @Column(name = "buff_category_id")
    private Long buffCategoryId;

    /** Nhãn giá hiển thị trên nút và tin nhắn hướng dẫn (legacy, hiện tính tự động từ buffUnitCostVnd + công thức lãi) */
    @Column(name = "buff_price_label", length = 100)
    private String buffPriceLabel;

    /** Giá gốc bên nguồn cho 1B token (VNĐ), tự động đồng bộ từ /api/buff/check */
    @Column(name = "buff_unit_cost_vnd", precision = 19, scale = 2)
    private BigDecimal buffUnitCostVnd;

    /** Thời điểm gần nhất đồng bộ giá gốc Buff Token từ nguồn */
    @Column(name = "buff_cost_synced_at")
    private LocalDateTime buffCostSyncedAt;

    /** PER_BILLION | FIXED_PER_ORDER | PERCENT */
    @Builder.Default
    @Column(name = "buff_pricing_mode", nullable = false, length = 30)
    private String buffPricingMode = "PER_BILLION";

    @Builder.Default
    @Column(name = "buff_markup_value", nullable = false, precision = 19, scale = 2)
    private BigDecimal buffMarkupValue = new BigDecimal("500.00");

    @Builder.Default
    @Column(name = "buff_min_profit", nullable = false, precision = 19, scale = 2)
    private BigDecimal buffMinProfit = new BigDecimal("2000.00");

    @Builder.Default
    @Column(name = "buff_rounding_step", nullable = false)
    private Integer buffRoundingStep = 1000;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
