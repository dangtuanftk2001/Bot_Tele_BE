package com.botshop.crypto.entity;

import com.botshop.common.security.EncryptedStringConverter;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "usdt_payment_config")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UsdtPaymentConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Builder.Default
    @Column(name = "is_enabled", nullable = false)
    private Boolean isEnabled = false;

    @Builder.Default
    @Column(name = "exchange_rate_vnd", nullable = false, precision = 19, scale = 2)
    private BigDecimal exchangeRateVnd = new BigDecimal("25500.00");

    @Builder.Default
    @Column(name = "payment_timeout_minutes", nullable = false)
    private Integer paymentTimeoutMinutes = 10;

    @Builder.Default
    @Column(name = "min_deposit_usdt", nullable = false, precision = 19, scale = 4)
    private BigDecimal minDepositUsdt = new BigDecimal("1.0000");

    @Builder.Default
    @Column(name = "bep20_enabled", nullable = false)
    private Boolean bep20Enabled = false;

    @Column(name = "bep20_wallet_address", length = 128)
    private String bep20WalletAddress;

    @Builder.Default
    @Column(name = "bep20_rpc_url", length = 500)
    private String bep20RpcUrl = "https://bsc-rpc.publicnode.com";

    @Builder.Default
    @Column(name = "trc20_enabled", nullable = false)
    private Boolean trc20Enabled = false;

    @Column(name = "trc20_wallet_address", length = 128)
    private String trc20WalletAddress;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "trongrid_api_key", length = 1100)
    private String trongridApiKey;

    @Builder.Default
    @Column(name = "binance_enabled", nullable = false)
    private Boolean binanceEnabled = false;

    @Column(name = "binance_pay_id", length = 128)
    private String binancePayId;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "binance_api_key", length = 1100)
    private String binanceApiKey;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "binance_api_secret", length = 1100)
    private String binanceApiSecret;

    @Column(name = "bep20_last_scanned_block")
    private Long bep20LastScannedBlock;

    @Column(name = "trc20_last_scanned_ts")
    private Long trc20LastScannedTs;

    @Column(name = "binance_last_scanned_ts")
    private Long binanceLastScannedTs;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public boolean isBep20Ready() {
        return Boolean.TRUE.equals(isEnabled)
                && Boolean.TRUE.equals(bep20Enabled)
                && bep20WalletAddress != null && !bep20WalletAddress.isBlank();
    }

    public boolean isTrc20Ready() {
        return Boolean.TRUE.equals(isEnabled)
                && Boolean.TRUE.equals(trc20Enabled)
                && trc20WalletAddress != null && !trc20WalletAddress.isBlank();
    }

    public boolean isBinanceReady() {
        return Boolean.TRUE.equals(isEnabled)
                && Boolean.TRUE.equals(binanceEnabled)
                && binancePayId != null && !binancePayId.isBlank()
                && binanceApiKey != null && !binanceApiKey.isBlank()
                && binanceApiSecret != null && !binanceApiSecret.isBlank();
    }

    public boolean hasAnyReadyNetwork() {
        return isBep20Ready() || isTrc20Ready() || isBinanceReady();
    }
}
