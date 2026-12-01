package com.botshop.crypto.service;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.model.UsdtPollingMode;
import com.botshop.crypto.repository.UsdtIncomingTxRepository;
import com.botshop.crypto.repository.UsdtPaymentRequestRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Điều phối Adaptive Polling cho BEP20, TRC20 và Binance Pay:
 * - Ba chế độ độc lập cho từng mạng (ACTIVE > RECOVERY > IDLE):
 *   + ACTIVE: Có đơn PENDING -> 25s (APP_USDT_ACTIVE_INTERVAL_MS).
 *   + RECOVERY: Không có PENDING nhưng có đơn hết hạn trong 15 phút gần nhất -> 60s (APP_USDT_RECOVERY_INTERVAL_MS).
 *   + IDLE: Còn lại -> 300s (APP_USDT_IDLE_INTERVAL_MS).
 * - Tách rời Ingestion (Payment Inbox V18 + checkpoint) và Matching Worker.
 * - Không cho phép chu kỳ quét chạy chồng chéo; có exponential backoff khi RPC lỗi/rate-limit.
 */
@Slf4j
@Component
public class UsdtPaymentPollingScheduler {

    private static final List<String> PENDING_INBOX_STATUSES = List.of("NEW", "PROCESSING");
    private static final long MAX_BACKOFF_CAP_MS = 600_000L; // 10 phút tối đa cho backoff RPC

    public record NetworkDemand(long pendingCount, long recentExpiredCount, Instant earliestPendingCreatedAt) {}

    public static final class NetworkPollState {
        private boolean enabled;
        private UsdtPollingMode mode;
        private Instant lastScanAt;
        private Instant nextScanAt;
        private int consecutiveFailures;
        private boolean immediateRequested;

        public boolean isEnabled() { return enabled; }
        public UsdtPollingMode getMode() { return mode; }
        public Instant getLastScanAt() { return lastScanAt; }
        public Instant getNextScanAt() { return nextScanAt; }
        public int getConsecutiveFailures() { return consecutiveFailures; }
    }

    private final UsdtBlockchainIngestionService ingestionService;
    private final UsdtInboxMatchingWorker matchingWorker;
    private final UsdtPaymentService paymentService;
    private final UsdtPaymentRequestRepository requestRepository;
    private final UsdtIncomingTxRepository inboxRepository;
    private final Clock clock;
    private final Executor wakeupExecutor;
    private final ExecutorService ownedExecutor;

    private final long activeIntervalMs;
    private final long recoveryIntervalMs;
    private final long idleIntervalMs;
    private final long recoveryWindowMinutes;

    private final ReentrantLock pollLock = new ReentrantLock();
    private final AtomicBoolean wakeupQueued = new AtomicBoolean(false);
    private final Map<UsdtNetwork, NetworkPollState> networkStates = new EnumMap<>(UsdtNetwork.class);
    private volatile Boolean lastMasterEnabled = null;

    @Autowired
    public UsdtPaymentPollingScheduler(
            UsdtBlockchainIngestionService ingestionService,
            UsdtInboxMatchingWorker matchingWorker,
            UsdtPaymentService paymentService,
            UsdtPaymentRequestRepository requestRepository,
            UsdtIncomingTxRepository inboxRepository,
            @Value("${app.usdt.active-interval-ms:${app.usdt.poll-interval-ms:25000}}") long activeIntervalMs,
            @Value("${app.usdt.recovery-interval-ms:60000}") long recoveryIntervalMs,
            @Value("${app.usdt.idle-interval-ms:300000}") long idleIntervalMs,
            @Value("${app.usdt.recovery-window-minutes:15}") long recoveryWindowMinutes
    ) {
        this(ingestionService, matchingWorker, paymentService, requestRepository, inboxRepository,
                Clock.systemDefaultZone(), createSingleDaemonExecutor(),
                activeIntervalMs, recoveryIntervalMs, idleIntervalMs, recoveryWindowMinutes);
    }

    public UsdtPaymentPollingScheduler(
            UsdtBlockchainIngestionService ingestionService,
            UsdtInboxMatchingWorker matchingWorker,
            UsdtPaymentService paymentService,
            UsdtPaymentRequestRepository requestRepository,
            UsdtIncomingTxRepository inboxRepository,
            Clock clock,
            Executor wakeupExecutor,
            long activeIntervalMs,
            long recoveryIntervalMs,
            long idleIntervalMs,
            long recoveryWindowMinutes
    ) {
        this(ingestionService, matchingWorker, paymentService, requestRepository, inboxRepository,
                clock, wakeupExecutor, null,
                activeIntervalMs, recoveryIntervalMs, idleIntervalMs, recoveryWindowMinutes);
    }

    private UsdtPaymentPollingScheduler(
            UsdtBlockchainIngestionService ingestionService,
            UsdtInboxMatchingWorker matchingWorker,
            UsdtPaymentService paymentService,
            UsdtPaymentRequestRepository requestRepository,
            UsdtIncomingTxRepository inboxRepository,
            Clock clock,
            ExecutorService ownedExecutor,
            long activeIntervalMs,
            long recoveryIntervalMs,
            long idleIntervalMs,
            long recoveryWindowMinutes
    ) {
        this(ingestionService, matchingWorker, paymentService, requestRepository, inboxRepository,
                clock, ownedExecutor, ownedExecutor,
                activeIntervalMs, recoveryIntervalMs, idleIntervalMs, recoveryWindowMinutes);
    }

    private UsdtPaymentPollingScheduler(
            UsdtBlockchainIngestionService ingestionService,
            UsdtInboxMatchingWorker matchingWorker,
            UsdtPaymentService paymentService,
            UsdtPaymentRequestRepository requestRepository,
            UsdtIncomingTxRepository inboxRepository,
            Clock clock,
            Executor wakeupExecutor,
            ExecutorService ownedExecutor,
            long activeIntervalMs,
            long recoveryIntervalMs,
            long idleIntervalMs,
            long recoveryWindowMinutes
    ) {
        this.ingestionService = ingestionService;
        this.matchingWorker = matchingWorker;
        this.paymentService = paymentService;
        this.requestRepository = requestRepository;
        this.inboxRepository = inboxRepository;
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
        this.wakeupExecutor = wakeupExecutor != null ? wakeupExecutor : Runnable::run;
        this.ownedExecutor = ownedExecutor;
        this.activeIntervalMs = Math.max(5_000L, activeIntervalMs);
        this.recoveryIntervalMs = Math.max(this.activeIntervalMs, recoveryIntervalMs);
        this.idleIntervalMs = Math.max(this.recoveryIntervalMs, idleIntervalMs);
        this.recoveryWindowMinutes = Math.max(1L, recoveryWindowMinutes);
        for (UsdtNetwork net : UsdtNetwork.values()) {
            networkStates.put(net, new NetworkPollState());
        }
    }

    private static ExecutorService createSingleDaemonExecutor() {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "usdt-adaptive-wakeup");
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    public void shutdown() {
        if (ownedExecutor != null) {
            ownedExecutor.shutdownNow();
        }
    }

    @Scheduled(fixedDelayString = "${app.usdt.scheduler-tick-ms:5000}", initialDelay = 10000)
    public void pollPendingUsdtPayments() {
        if (!pollLock.tryLock()) {
            // Đảm bảo không bao giờ chạy chồng chéo hai chu kỳ quét
            return;
        }
        try {
            do {
                wakeupQueued.set(false);
                runAdaptiveCycle();
            } while (wakeupQueued.get());
        } finally {
            pollLock.unlock();
        }
    }

    /**
     * Kích hoạt khi có đơn USDT mới (nạp ví hoặc thanh toán đơn hàng):
     * đánh dấu mạng cần quét ngay ở chế độ ACTIVE mà không tạo tiến trình riêng cho từng đơn.
     */
    public void onNewPendingRequest(UsdtNetwork network) {
        if (network == null) {
            return;
        }
        NetworkPollState state = networkStates.get(network);
        synchronized (state) {
            state.immediateRequested = true;
            if (state.consecutiveFailures == 0) {
                state.nextScanAt = clock.instant();
            }
        }
        wakeupQueued.set(true);
        if (!pollLock.isLocked()) {
            try {
                wakeupExecutor.execute(this::pollPendingUsdtPayments);
            } catch (Exception e) {
                log.debug("Không gửi được tín hiệu đánh thức quét USDT ngay: {}", e.getMessage());
            }
        }
    }

    public NetworkPollState snapshotState(UsdtNetwork network) {
        NetworkPollState src = networkStates.get(network);
        NetworkPollState copy = new NetworkPollState();
        if (src == null) return copy;
        synchronized (src) {
            copy.enabled = src.enabled;
            copy.mode = src.mode;
            copy.lastScanAt = src.lastScanAt;
            copy.nextScanAt = src.nextScanAt;
            copy.consecutiveFailures = src.consecutiveFailures;
            copy.immediateRequested = src.immediateRequested;
        }
        return copy;
    }

    private void runAdaptiveCycle() {
        Instant now = clock.instant();
        UsdtPaymentConfig config;
        try {
            config = ingestionService.loadConfig();
        } catch (Exception e) {
            log.warn("Lỗi tải cấu hình USDT: {}", e.getMessage());
            return;
        }

        boolean masterEnabled = config != null && Boolean.TRUE.equals(config.getIsEnabled());
        if (!masterEnabled) {
            if (!Boolean.FALSE.equals(lastMasterEnabled)) {
                log.info("Cổng thanh toán USDT đang TẮT — tạm ngừng quét blockchain/API.");
                lastMasterEnabled = Boolean.FALSE;
            }
            for (UsdtNetwork net : UsdtNetwork.values()) {
                disableNetworkState(net, false);
            }
            return;
        }
        if (Boolean.FALSE.equals(lastMasterEnabled)) {
            log.info("Cổng thanh toán USDT đã BẬT trở lại.");
        }
        lastMasterEnabled = Boolean.TRUE;

        boolean anyReady = false;
        for (UsdtNetwork net : UsdtNetwork.values()) {
            if (UsdtBlockchainIngestionService.isNetworkReady(config, net)) {
                anyReady = true;
            } else {
                disableNetworkState(net, true);
            }
        }
        if (!anyReady) {
            return;
        }

        Map<UsdtNetwork, NetworkDemand> demandMap = fetchNetworkDemand(now);
        long totalPending = demandMap.values().stream().mapToLong(NetworkDemand::pendingCount).sum();

        int totalInserted = 0;
        for (UsdtNetwork network : UsdtNetwork.values()) {
            if (!UsdtBlockchainIngestionService.isNetworkReady(config, network)) {
                continue;
            }
            NetworkDemand demand = demandMap.getOrDefault(network, new NetworkDemand(0L, 0L, null));
            UsdtPollingMode targetMode = resolveMode(demand);
            long targetIntervalMs = intervalForMode(targetMode);

            NetworkPollState state = networkStates.get(network);
            boolean shouldScanNow;
            synchronized (state) {
                if (!state.enabled) {
                    state.enabled = true;
                    state.nextScanAt = null;
                    state.consecutiveFailures = 0;
                }
                UsdtPollingMode prevMode = state.mode;
                if (prevMode != targetMode) {
                    log.info("USDT [{}] chuyển chế độ quét: {} -> {} (interval={}ms, pending={}, expiredRecent={})",
                            network, prevMode != null ? prevMode : "INIT", targetMode,
                            targetIntervalMs, demand.pendingCount(), demand.recentExpiredCount());
                    // Nếu nâng cấp lên chế độ nhanh hơn (IDLE -> RECOVERY/ACTIVE hoặc RECOVERY -> ACTIVE), rút ngắn lịch chờ ngay
                    if (prevMode != null && targetMode.ordinal() < prevMode.ordinal() && state.consecutiveFailures == 0) {
                        Instant acceleratedDue = (targetMode == UsdtPollingMode.ACTIVE)
                                ? now
                                : (state.lastScanAt != null ? state.lastScanAt.plusMillis(targetIntervalMs) : now);
                        if (state.nextScanAt == null || acceleratedDue.isBefore(state.nextScanAt)) {
                            state.nextScanAt = acceleratedDue;
                        }
                    }
                    state.mode = targetMode;
                }
                if (state.immediateRequested && state.consecutiveFailures == 0) {
                    state.nextScanAt = now;
                }
                state.immediateRequested = false;
                shouldScanNow = (state.nextScanAt == null || !now.isBefore(state.nextScanAt));
            }

            if (!shouldScanNow) {
                continue;
            }

            UsdtBlockchainIngestionService.NetworkIngestionOutcome outcome;
            try {
                outcome = ingestionService.ingestNetwork(config, network, demand.earliestPendingCreatedAt());
            } catch (Exception e) {
                log.warn("Lỗi quét USDT [{}] (áp dụng backoff): {}", network, e.getMessage());
                outcome = new UsdtBlockchainIngestionService.NetworkIngestionOutcome(true, false, 0);
            }

            synchronized (state) {
                state.lastScanAt = now;
                if (outcome.success()) {
                    if (state.consecutiveFailures > 0) {
                        log.info("USDT [{}] kết nối RPC/API phục hồi sau {} lần lỗi — trở lại chu kỳ {} ({}ms).",
                                network, state.consecutiveFailures, targetMode, targetIntervalMs);
                    }
                    state.consecutiveFailures = 0;
                    state.nextScanAt = now.plusMillis(targetIntervalMs);
                    totalInserted += outcome.insertedCount();
                } else {
                    state.consecutiveFailures++;
                    long backoffMs = computeBackoffMs(targetIntervalMs, state.consecutiveFailures);
                    state.nextScanAt = now.plusMillis(backoffMs);
                    log.warn("USDT [{}] RPC/API lỗi hoặc rate-limit (lần {}), exponential backoff {}ms (mode={}).",
                            network, state.consecutiveFailures, backoffMs, targetMode);
                }
            }
        }

        // Chỉ kích hoạt Matching Worker khi vừa nhận giao dịch mới hoặc còn item chưa xử lý trong Inbox
        try {
            if (totalInserted > 0 || (inboxRepository != null && inboxRepository.existsByStatusIn(PENDING_INBOX_STATUSES))) {
                matchingWorker.processPendingInbox();
            }
        } catch (Exception e) {
            log.warn("Lỗi vòng đối soát Inbox USDT (Matching): {}", e.getMessage());
        }

        // Chỉ kiểm tra hủy đơn quá hạn khi có ít nhất 1 đơn PENDING trong hệ thống
        if (totalPending > 0) {
            try {
                paymentService.expireOverdueRequests();
            } catch (Exception e) {
                log.warn("Lỗi hủy yêu cầu USDT quá hạn: {}", e.getMessage());
            }
        }
    }

    private void disableNetworkState(UsdtNetwork network, boolean logOnDisable) {
        NetworkPollState state = networkStates.get(network);
        synchronized (state) {
            if (state.enabled && logOnDisable) {
                log.info("Cổng USDT [{}] đã TẮT — ngừng quét mạng này.", network);
            }
            state.enabled = false;
            state.mode = null;
            state.nextScanAt = null;
            state.consecutiveFailures = 0;
            state.immediateRequested = false;
        }
    }

    private Map<UsdtNetwork, NetworkDemand> fetchNetworkDemand(Instant now) {
        Map<UsdtNetwork, NetworkDemand> result = new EnumMap<>(UsdtNetwork.class);
        LocalDateTime recoveryCutoff = LocalDateTime.ofInstant(now, clock.getZone()).minusMinutes(recoveryWindowMinutes);
        List<Object[]> rows = requestRepository.summarizeNetworkPollingDemand(recoveryCutoff);
        if (rows == null) {
            return result;
        }
        for (Object[] row : rows) {
            if (row == null || row.length < 4 || row[0] == null) continue;
            UsdtNetwork net = UsdtNetwork.fromCode(row[0].toString());
            if (net == null) continue;
            long pending = row[1] instanceof Number n ? n.longValue() : 0L;
            long recentExpired = row[2] instanceof Number n ? n.longValue() : 0L;
            Instant earliestPending = row[3] instanceof LocalDateTime ldt
                    ? ldt.atZone(clock.getZone()).toInstant()
                    : null;
            result.put(net, new NetworkDemand(pending, recentExpired, earliestPending));
        }
        return result;
    }

    public static UsdtPollingMode resolveMode(NetworkDemand demand) {
        if (demand != null && demand.pendingCount() > 0L) {
            return UsdtPollingMode.ACTIVE;
        }
        if (demand != null && demand.recentExpiredCount() > 0L) {
            return UsdtPollingMode.RECOVERY;
        }
        return UsdtPollingMode.IDLE;
    }

    public long intervalForMode(UsdtPollingMode mode) {
        return switch (mode) {
            case ACTIVE -> activeIntervalMs;
            case RECOVERY -> recoveryIntervalMs;
            case IDLE -> idleIntervalMs;
        };
    }

    public long computeBackoffMs(long modeIntervalMs, int consecutiveFailures) {
        int shift = Math.max(1, Math.min(consecutiveFailures, 6));
        long expDelay = activeIntervalMs * (1L << shift);
        long maxAllowed = Math.max(idleIntervalMs, MAX_BACKOFF_CAP_MS);
        return Math.min(maxAllowed, Math.max(modeIntervalMs, expDelay));
    }
}
