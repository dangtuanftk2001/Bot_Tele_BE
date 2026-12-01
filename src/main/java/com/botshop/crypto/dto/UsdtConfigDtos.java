package com.botshop.crypto.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class UsdtConfigDtos {

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UsdtConfigDto {
        private Long id;
        private Boolean isEnabled;
        private BigDecimal exchangeRateVnd;
        private Integer paymentTimeoutMinutes;
        private BigDecimal minDepositUsdt;

        private Boolean bep20Enabled;
        private String bep20WalletAddress;
        private String bep20RpcUrl;

        private Boolean trc20Enabled;
        private String trc20WalletAddress;
        private Boolean hasTrongridApiKey;
        private String trongridApiKeyMasked;

        private Boolean binanceEnabled;
        private String binancePayId;
        private Boolean hasBinanceApiKey;
        private String binanceApiKeyMasked;
        private Boolean hasBinanceApiSecret;

        private LocalDateTime updatedAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UsdtConfigSaveRequest {
        private Boolean isEnabled;
        private BigDecimal exchangeRateVnd;
        private Integer paymentTimeoutMinutes;
        private BigDecimal minDepositUsdt;

        private Boolean bep20Enabled;
        private String bep20WalletAddress;
        private String bep20RpcUrl;

        private Boolean trc20Enabled;
        private String trc20WalletAddress;
        private String trongridApiKey;
        private Boolean clearTrongridApiKey;

        private Boolean binanceEnabled;
        private String binancePayId;
        private String binanceApiKey;
        private String binanceApiSecret;
        private Boolean clearBinanceCredentials;

        private String adminPassword;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TestConnectionRequest {
        /** BEP20 | TRC20 | BINANCE */
        private String network;
        private String walletAddress;
        private String rpcUrl;
        private String trongridApiKey;
        private String binancePayId;
        private String binanceApiKey;
        private String binanceApiSecret;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TestConnectionResponse {
        private boolean success;
        private String network;
        private String message;
    }
}
