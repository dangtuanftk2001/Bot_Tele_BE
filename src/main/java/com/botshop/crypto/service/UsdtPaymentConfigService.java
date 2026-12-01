package com.botshop.crypto.service;

import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.SensitiveActionRateLimiter;
import com.botshop.crypto.dto.UsdtConfigDtos.*;
import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.repository.UsdtPaymentConfigRepository;
import com.botshop.crypto.scanner.Bep20UsdtScanner;
import com.botshop.crypto.scanner.BinancePayScanner;
import com.botshop.crypto.scanner.Trc20UsdtScanner;
import com.botshop.user.AdminAuditLog;
import com.botshop.user.AdminAuditLogRepository;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Slf4j
@Service
public class UsdtPaymentConfigService {

    private final UsdtPaymentConfigRepository configRepository;
    private final Bep20UsdtScanner bep20Scanner;
    private final Trc20UsdtScanner trc20Scanner;
    private final BinancePayScanner binanceScanner;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SensitiveActionRateLimiter rateLimiter;
    private final AdminAuditLogRepository auditLogRepository;

    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.botshop.bot.i18n.BotLocaleService botLocaleService;

    @Autowired
    public UsdtPaymentConfigService(
            UsdtPaymentConfigRepository configRepository,
            Bep20UsdtScanner bep20Scanner,
            Trc20UsdtScanner trc20Scanner,
            BinancePayScanner binanceScanner,
            @Autowired(required = false) UserRepository userRepository,
            @Autowired(required = false) PasswordEncoder passwordEncoder,
            @Autowired(required = false) SensitiveActionRateLimiter rateLimiter,
            @Autowired(required = false) AdminAuditLogRepository auditLogRepository
    ) {
        this.configRepository = configRepository;
        this.bep20Scanner = bep20Scanner;
        this.trc20Scanner = trc20Scanner;
        this.binanceScanner = binanceScanner;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.auditLogRepository = auditLogRepository;
    }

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
        return saveConfig(req, null);
    }

    @Transactional
    public UsdtConfigDto saveConfig(UsdtConfigSaveRequest req, String actorUsername) {
        UsdtPaymentConfig entity = configRepository.findFirstByOrderByIdAsc()
                .orElseGet(() -> UsdtPaymentConfig.builder().build());

        List<String> sensitiveChanges = detectSensitiveChanges(entity, req);
        if (!sensitiveChanges.isEmpty() && userRepository != null && passwordEncoder != null) {
            verifyStepUpPassword(req.getAdminPassword(), actorUsername, entity.getId(), sensitiveChanges);
        }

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
            entity.setBep20RpcUrl(rpc.isEmpty()
                    ? Bep20UsdtScanner.DEFAULT_BSC_RPC_URL
                    : Bep20UsdtScanner.validateRpcUrl(rpc));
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
        if (!sensitiveChanges.isEmpty()) {
            recordAuditLog(actorUsername != null ? actorUsername : "SYSTEM", saved.getId(), sensitiveChanges);
        }
        return toDto(saved);
    }

    private List<String> detectSensitiveChanges(UsdtPaymentConfig current, UsdtConfigSaveRequest req) {
        List<String> changes = new ArrayList<>();
        if (req.getIsEnabled() != null && !Objects.equals(Boolean.TRUE.equals(current.getIsEnabled()), req.getIsEnabled())) {
            changes.add("isEnabled=" + req.getIsEnabled());
        }
        if (req.getBep20WalletAddress() != null) {
            String next = trimToNull(req.getBep20WalletAddress());
            if (!Objects.equals(trimToNull(current.getBep20WalletAddress()), next)) {
                changes.add("bep20Wallet:" + maskAddress(current.getBep20WalletAddress()) + "->" + maskAddress(next));
            }
        }
        if (req.getBep20RpcUrl() != null) {
            String next = trimToNull(req.getBep20RpcUrl());
            if (!Objects.equals(trimToNull(current.getBep20RpcUrl()), next)) {
                changes.add("bep20RpcUrl");
            }
        }
        if (req.getTrc20WalletAddress() != null) {
            String next = trimToNull(req.getTrc20WalletAddress());
            if (!Objects.equals(trimToNull(current.getTrc20WalletAddress()), next)) {
                changes.add("trc20Wallet:" + maskAddress(current.getTrc20WalletAddress()) + "->" + maskAddress(next));
            }
        }
        if (Boolean.TRUE.equals(req.getClearTrongridApiKey()) || (req.getTrongridApiKey() != null && !req.getTrongridApiKey().isBlank())) {
            changes.add("trongridApiKey");
        }
        if (req.getBinancePayId() != null) {
            String next = trimToNull(req.getBinancePayId());
            if (!Objects.equals(trimToNull(current.getBinancePayId()), next)) {
                changes.add("binancePayId:" + maskAddress(current.getBinancePayId()) + "->" + maskAddress(next));
            }
        }
        if (Boolean.TRUE.equals(req.getClearBinanceCredentials())
                || (req.getBinanceApiKey() != null && !req.getBinanceApiKey().isBlank())
                || (req.getBinanceApiSecret() != null && !req.getBinanceApiSecret().isBlank())) {
            changes.add("binanceCredentials");
        }
        return changes;
    }

    private void verifyStepUpPassword(String adminPassword, String currentUsername, Long targetId, List<String> changes) {
        if (rateLimiter != null) {
            rateLimiter.checkAllowed(currentUsername);
        }
        if (adminPassword == null || adminPassword.trim().isEmpty()) {
            log.warn("USDT_CONFIG_UPDATE_REJECTED actor={} configId={} changes={} reason=MISSING_STEP_UP_PASSWORD",
                    currentUsername, targetId, changes);
            throw new BusinessException("Vui lòng nhập mật khẩu tài khoản Admin để xác nhận thay đổi ví/khóa USDT!");
        }
        if (actorUsernameIsBlank(currentUsername)) {
            throw new BusinessException("Không xác định được tài khoản Admin thực hiện thao tác.");
        }
        User currentUser = userRepository.findByUsername(currentUsername).orElse(null);
        boolean isValidAdmin = currentUser != null
                && Boolean.TRUE.equals(currentUser.getIsActive())
                && !Boolean.TRUE.equals(currentUser.getIsDeleted())
                && currentUser.getRole() == Role.ADMIN
                && passwordEncoder.matches(adminPassword, currentUser.getPassword());

        if (!isValidAdmin) {
            if (rateLimiter != null) {
                rateLimiter.recordFailedAttempt(currentUsername);
            }
            log.warn("USDT_CONFIG_UPDATE_FAILED actor={} configId={} changes={} reason=INVALID_CREDENTIALS",
                    currentUsername, targetId, changes);
            throw new BusinessException("Mật khẩu Admin không chính xác. Không thể lưu cấu hình USDT!");
        }
        if (rateLimiter != null) {
            rateLimiter.reset(currentUsername);
        }
    }

    private void recordAuditLog(String actor, Long configId, List<String> changes) {
        String detailText = String.join(", ", changes);
        log.info("USDT_CONFIG_SENSITIVE_UPDATE actor={} configId={} changes={}", actor, configId, detailText);
        if (auditLogRepository != null) {
            try {
                auditLogRepository.save(AdminAuditLog.builder()
                        .adminUsername(actor)
                        .actionType("USDT_CONFIG_UPDATE")
                        .targetId(configId != null ? String.valueOf(configId) : "1")
                        .details(detailText)
                        .build());
            } catch (Exception e) {
                log.warn("Không ghi được AdminAuditLog cho USDT_CONFIG_UPDATE: {}", e.getMessage());
            }
        }
    }

    private final java.util.concurrent.ConcurrentHashMap<String, long[]> testConnWindow = new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean actorUsernameIsBlank(String username) {
        return username == null || username.trim().isEmpty();
    }

    private void checkTestConnectionRateLimit(String actor) {
        String key = actor != null && !actor.isBlank() ? actor.trim() : "anon";
        long now = System.currentTimeMillis();
        if (testConnWindow.size() > 1_000) {
            testConnWindow.clear();
        }
        long[] slot = testConnWindow.compute(key, (k, prev) -> {
            if (prev == null || (now - prev[0]) > 60_000L) {
                return new long[]{now, 1L};
            }
            prev[1]++;
            return prev;
        });
        if (slot[1] > 10L) {
            throw new BusinessException("Bạn đã bấm kiểm tra kết nối quá 10 lần/phút. Vui lòng chờ giây lát để tránh bị giới hạn IP từ sàn/RPC.");
        }
    }

    @Transactional
    public void updateScanCheckpoint(UsdtNetwork network, Long checkpointValue) {
        if (network == null || checkpointValue == null || checkpointValue <= 0L) {
            return;
        }
        configRepository.findFirstByOrderByIdAsc().ifPresent(cfg -> {
            boolean updated = false;
            switch (network) {
                case BEP20 -> {
                    if (cfg.getBep20LastScannedBlock() == null || checkpointValue > cfg.getBep20LastScannedBlock()) {
                        cfg.setBep20LastScannedBlock(checkpointValue);
                        updated = true;
                    }
                }
                case TRC20 -> {
                    if (cfg.getTrc20LastScannedTs() == null || checkpointValue > cfg.getTrc20LastScannedTs()) {
                        cfg.setTrc20LastScannedTs(checkpointValue);
                        updated = true;
                    }
                }
                case BINANCE -> {
                    if (cfg.getBinanceLastScannedTs() == null || checkpointValue > cfg.getBinanceLastScannedTs()) {
                        cfg.setBinanceLastScannedTs(checkpointValue);
                        updated = true;
                    }
                }
            }
            if (updated) {
                configRepository.save(cfg);
            }
        });
    }

    @Transactional(readOnly = true)
    public TestConnectionResponse testConnection(TestConnectionRequest req) {
        return testConnection(req, null);
    }

    @Transactional(readOnly = true)
    public TestConnectionResponse testConnection(TestConnectionRequest req, String actorUsername) {
        checkTestConnectionRateLimit(actorUsername);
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

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String maskAddress(String addr) {
        if (addr == null || addr.isBlank()) return "EMPTY";
        String t = addr.trim();
        if (t.length() <= 10) return t;
        return t.substring(0, 6) + "..." + t.substring(t.length() - 4);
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
