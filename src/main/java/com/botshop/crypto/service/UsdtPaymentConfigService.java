package com.botshop.crypto.service;

import com.botshop.crypto.dto.UsdtConfigDtos.*;
import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.repository.UsdtPaymentConfigRepository;
import com.botshop.crypto.scanner.Bep20UsdtScanner;
import com.botshop.crypto.scanner.BinancePayScanner;
import com.botshop.crypto.scanner.Trc20UsdtScanner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Service
@RequiredArgsConstructor
public class UsdtPaymentConfigService {

    private final UsdtPaymentConfigRepository configRepository;
    private final Bep20UsdtScanner bep20Scanner;
    private final Trc20UsdtScanner trc20Scanner;
    private final BinancePayScanner binanceScanner;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.botshop.bot.i18n.BotLocaleService botLocaleService;

    @Transactional(readOnly = true)
    public UsdtPaymentConfig getActiveConfigEntity() {
        return configRepository.findFirstByOrderByIdAsc().orElseGet(() -> UsdtPaymentConfig.builder().build());
    }

    @Transactional(readOnly = true)
    public UsdtConfigDto getConfig() {
        return toDto(getActiveConfigEntity());
    }

    @Transactional
    public UsdtConfigDto saveConfig(UsdtConfigSaveRequest req) {
        UsdtPaymentConfig entity = configRepository.findFirstByOrderByIdAsc()
                .orElseGet(() -> UsdtPaymentConfig.builder().build());

        if (req.getIsEnabled() != null) {
            entity.setIsEnabled(req.getIsEnabled());
        }
        if (req.getExchangeRateVnd() != null) {
            if (req.getExchangeRateVnd().compareTo(BigDecimal.valueOf(1000)) < 0) {
                throw new IllegalArgumentException("Tỷ giá USDT → VND không hợp lệ (tối thiểu 1,000đ).");
            }
            entity.setExchangeRateVnd(req.getExchangeRateVnd());
        }
        if (req.getPaymentTimeoutMinutes() != null) {
            int timeout = Math.max(3, Math.min(60, req.getPaymentTimeoutMinutes()));
            entity.setPaymentTimeoutMinutes(timeout);
        }
        if (req.getMinDepositUsdt() != null) {
            if (req.getMinDepositUsdt().compareTo(new BigDecimal("0.1")) < 0) {
                throw new IllegalArgumentException("Mức nạp tối thiểu phải từ 0.1 USDT trở lên.");
            }
            entity.setMinDepositUsdt(req.getMinDepositUsdt());
        }

        // BEP20
        if (req.getBep20Enabled() != null) {
            entity.setBep20Enabled(req.getBep20Enabled());
        }
        if (req.getBep20WalletAddress() != null) {
            String addr = req.getBep20WalletAddress().trim();
            if (!addr.isEmpty() && Bep20UsdtScanner.normalizeEvmAddress(addr) == null) {
                throw new IllegalArgumentException("Địa chỉ ví BEP20 không hợp lệ (phải bắt đầu bằng 0x và dài 42 ký tự).");
            }
            entity.setBep20WalletAddress(addr.isEmpty() ? null : addr);
        }
        if (req.getBep20RpcUrl() != null) {
            String rpc = req.getBep20RpcUrl().trim();
            entity.setBep20RpcUrl(rpc.isEmpty() ? "https://bsc-dataseed.binance.org" : rpc);
        }

        // TRC20
        if (req.getTrc20Enabled() != null) {
            entity.setTrc20Enabled(req.getTrc20Enabled());
        }
        if (req.getTrc20WalletAddress() != null) {
            String addr = req.getTrc20WalletAddress().trim();
            if (!addr.isEmpty() && Trc20UsdtScanner.normalizeTronAddress(addr) == null) {
                throw new IllegalArgumentException("Địa chỉ ví TRON (TRC20) không hợp lệ (phải bắt đầu bằng T và dài 34 ký tự).");
            }
            entity.setTrc20WalletAddress(addr.isEmpty() ? null : addr);
        }
        if (Boolean.TRUE.equals(req.getClearTrongridApiKey())) {
            entity.setTrongridApiKey(null);
        } else if (req.getTrongridApiKey() != null && !req.getTrongridApiKey().isBlank()) {
            entity.setTrongridApiKey(req.getTrongridApiKey().trim());
        }

        // BINANCE
        if (req.getBinanceEnabled() != null) {
            entity.setBinanceEnabled(req.getBinanceEnabled());
        }
        if (req.getBinancePayId() != null) {
            String payId = req.getBinancePayId().trim();
            entity.setBinancePayId(payId.isEmpty() ? null : payId);
        }
        if (Boolean.TRUE.equals(req.getClearBinanceCredentials())) {
            entity.setBinanceApiKey(null);
            entity.setBinanceApiSecret(null);
        } else {
            if (req.getBinanceApiKey() != null && !req.getBinanceApiKey().isBlank()) {
                entity.setBinanceApiKey(req.getBinanceApiKey().trim());
            }
            if (req.getBinanceApiSecret() != null && !req.getBinanceApiSecret().isBlank()) {
                entity.setBinanceApiSecret(req.getBinanceApiSecret().trim());
            }
        }

        UsdtPaymentConfig saved = configRepository.save(entity);
        if (botLocaleService != null) {
            botLocaleService.invalidateRateCache();
        }
        return toDto(saved);
    }

    @Transactional(readOnly = true)
    public TestConnectionResponse testConnection(TestConnectionRequest req) {
        UsdtNetwork network = UsdtNetwork.fromCode(req != null ? req.getNetwork() : null);
        if (network == null) {
            return TestConnectionResponse.builder()
                    .success(false)
                    .network(req != null ? req.getNetwork() : "")
                    .message("Mạng không hợp lệ (chọn BEP20, TRC20 hoặc BINANCE).")
                    .build();
        }
        UsdtPaymentConfig saved = getActiveConfigEntity();
        try {
            String msg = switch (network) {
                case BEP20 -> {
                    String wallet = firstNonBlank(req.getWalletAddress(), saved.getBep20WalletAddress());
                    String rpc = firstNonBlank(req.getRpcUrl(), saved.getBep20RpcUrl());
                    yield bep20Scanner.testConnection(rpc, wallet);
                }
                case TRC20 -> {
                    String wallet = firstNonBlank(req.getWalletAddress(), saved.getTrc20WalletAddress());
                    String key = firstNonBlank(req.getTrongridApiKey(), saved.getTrongridApiKey());
                    yield trc20Scanner.testConnection(wallet, key);
                }
                case BINANCE -> {
                    String payId = firstNonBlank(req.getBinancePayId(), saved.getBinancePayId());
                    String key = firstNonBlank(req.getBinanceApiKey(), saved.getBinanceApiKey());
                    String secret = firstNonBlank(req.getBinanceApiSecret(), saved.getBinanceApiSecret());
                    yield binanceScanner.testConnection(key, secret, payId);
                }
            };
            return TestConnectionResponse.builder()
                    .success(true)
                    .network(network.getCode())
                    .message(msg)
                    .build();
        } catch (Exception e) {
            return TestConnectionResponse.builder()
                    .success(false)
                    .network(network.getCode())
                    .message(e.getMessage())
                    .build();
        }
    }

    private UsdtConfigDto toDto(UsdtPaymentConfig e) {
        return UsdtConfigDto.builder()
                .id(e.getId())
                .isEnabled(Boolean.TRUE.equals(e.getIsEnabled()))
                .exchangeRateVnd(e.getExchangeRateVnd())
                .paymentTimeoutMinutes(e.getPaymentTimeoutMinutes())
                .minDepositUsdt(e.getMinDepositUsdt())
                .bep20Enabled(Boolean.TRUE.equals(e.getBep20Enabled()))
                .bep20WalletAddress(e.getBep20WalletAddress())
                .bep20RpcUrl(e.getBep20RpcUrl())
                .trc20Enabled(Boolean.TRUE.equals(e.getTrc20Enabled()))
                .trc20WalletAddress(e.getTrc20WalletAddress())
                .hasTrongridApiKey(e.getTrongridApiKey() != null && !e.getTrongridApiKey().isBlank())
                .trongridApiKeyMasked(maskSecret(e.getTrongridApiKey()))
                .binanceEnabled(Boolean.TRUE.equals(e.getBinanceEnabled()))
                .binancePayId(e.getBinancePayId())
                .hasBinanceApiKey(e.getBinanceApiKey() != null && !e.getBinanceApiKey().isBlank())
                .binanceApiKeyMasked(maskSecret(e.getBinanceApiKey()))
                .hasBinanceApiSecret(e.getBinanceApiSecret() != null && !e.getBinanceApiSecret().isBlank())
                .updatedAt(e.getUpdatedAt())
                .build();
    }

    private static String firstNonBlank(String preferred, String fallback) {
        if (preferred != null && !preferred.isBlank()) {
            return preferred.trim();
        }
        return fallback != null ? fallback.trim() : null;
    }

    private static String maskSecret(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        if (trimmed.length() <= 8) return "••••••••";
        return trimmed.substring(0, 4) + "••••" + trimmed.substring(trimmed.length() - 4);
    }
}
