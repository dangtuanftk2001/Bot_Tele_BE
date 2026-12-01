package com.botshop.crypto.service;

import com.botshop.crypto.entity.UsdtIncomingTx;
import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.entity.UsdtPaymentRequest;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.repository.UsdtIncomingTxRepository;
import com.botshop.crypto.repository.UsdtPaymentConfigRepository;
import com.botshop.crypto.repository.UsdtPaymentRequestRepository;
import com.botshop.crypto.scanner.Bep20UsdtScanner;
import com.botshop.crypto.scanner.BinancePayScanner;
import com.botshop.crypto.scanner.Trc20UsdtScanner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * Giai đoạn 1 (Ingestion): Quét blockchain/sàn cho từng cổng USDT đang bật.
 * Đảm bảo Inbox-Before-Checkpoint trong CÙNG MỘT transaction database:
 * - Mọi giao dịch đọc được phải lưu bền vững vào `usdt_incoming_tx_inbox` thành công.
 * - Sau đó mới cập nhật checkpoint (`last_scanned_block` / `last_scanned_ts`).
 * - Nếu quá trình lưu Inbox lỗi -> rollback toàn bộ transaction -> checkpoint giữ nguyên để lần sau quét lại.
 */
@Slf4j
@Service
public class UsdtBlockchainIngestionService {

    public record NetworkIngestionOutcome(boolean ready, boolean success, int insertedCount) {}

    private final UsdtPaymentConfigRepository configRepository;
    private final UsdtIncomingTxRepository inboxRepository;
    private final UsdtPaymentRequestRepository requestRepository;
    private final Bep20UsdtScanner bep20Scanner;
    private final Trc20UsdtScanner trc20Scanner;
    private final BinancePayScanner binanceScanner;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public UsdtBlockchainIngestionService(
            UsdtPaymentConfigRepository configRepository,
            UsdtIncomingTxRepository inboxRepository,
            UsdtPaymentRequestRepository requestRepository,
            Bep20UsdtScanner bep20Scanner,
            Trc20UsdtScanner trc20Scanner,
            BinancePayScanner binanceScanner,
            PlatformTransactionManager transactionManager
    ) {
        this.configRepository = configRepository;
        this.inboxRepository = inboxRepository;
        this.requestRepository = requestRepository;
        this.bep20Scanner = bep20Scanner;
        this.trc20Scanner = trc20Scanner;
        this.binanceScanner = binanceScanner;
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
    }

    public UsdtPaymentConfig loadConfig() {
        return configRepository.findFirstByOrderByIdAsc().orElse(null);
    }

    public int ingestEnabledNetworks() {
        UsdtPaymentConfig config = loadConfig();
        if (config == null || !Boolean.TRUE.equals(config.getIsEnabled())) {
            return 0;
        }

        int totalInserted = 0;
        for (UsdtNetwork network : UsdtNetwork.values()) {
            if (isNetworkReady(config, network)) {
                Instant earliestHint = findEarliestPendingCreatedAt(network);
                totalInserted += ingestNetwork(config, network, earliestHint).insertedCount();
            }
        }
        return totalInserted;
    }

    public NetworkIngestionOutcome ingestNetwork(UsdtPaymentConfig config, UsdtNetwork network, Instant earliestHint) {
        if (config == null || !Boolean.TRUE.equals(config.getIsEnabled()) || network == null || !isNetworkReady(config, network)) {
            return new NetworkIngestionOutcome(false, true, 0);
        }

        return switch (network) {
            case BEP20 -> {
                Bep20UsdtScanner.Bep20ScanResult res = bep20Scanner.scanIncomingTransfers(config, earliestHint);
                if (!res.success() && res.lastSafeBlock() == null) {
                    yield new NetworkIngestionOutcome(true, false, 0);
                }
                int inserted = (res.lastSafeBlock() != null || !res.transfers().isEmpty())
                        ? persistBatchAndAdvanceCheckpoint(UsdtNetwork.BEP20, res.transfers(), res.lastSafeBlock())
                        : 0;
                yield new NetworkIngestionOutcome(true, res.success() || res.lastSafeBlock() != null, inserted);
            }
            case TRC20 -> {
                Trc20UsdtScanner.Trc20ScanResult res = trc20Scanner.scanIncomingTransfers(config, earliestHint);
                if (!res.success() && res.maxTimestampMs() == null) {
                    yield new NetworkIngestionOutcome(true, false, 0);
                }
                int inserted = (res.maxTimestampMs() != null || !res.transfers().isEmpty())
                        ? persistBatchAndAdvanceCheckpoint(UsdtNetwork.TRC20, res.transfers(), res.maxTimestampMs())
                        : 0;
                yield new NetworkIngestionOutcome(true, res.success() || res.maxTimestampMs() != null, inserted);
            }
            case BINANCE -> {
                BinancePayScanner.BinanceScanResult res = binanceScanner.scanIncomingTransfers(config, earliestHint);
                if (!res.success() && res.maxTimestampMs() == null) {
                    yield new NetworkIngestionOutcome(true, false, 0);
                }
                int inserted = (res.maxTimestampMs() != null || !res.transfers().isEmpty())
                        ? persistBatchAndAdvanceCheckpoint(UsdtNetwork.BINANCE, res.transfers(), res.maxTimestampMs())
                        : 0;
                yield new NetworkIngestionOutcome(true, res.success() || res.maxTimestampMs() != null, inserted);
            }
        };
    }

    public static boolean isNetworkReady(UsdtPaymentConfig config, UsdtNetwork network) {
        if (config == null || !Boolean.TRUE.equals(config.getIsEnabled()) || network == null) {
            return false;
        }
        return switch (network) {
            case BEP20 -> config.isBep20Ready();
            case TRC20 -> config.isTrc20Ready();
            case BINANCE -> config.isBinanceReady();
        };
    }

    /**
     * Lưu toàn bộ giao dịch mới vào Inbox VÀ nâng checkpoint trong cùng 1 transaction nguyên tử.
     */
    public int persistBatchAndAdvanceCheckpoint(UsdtNetwork network, List<IncomingUsdtTx> transfers, Long newCheckpoint) {
        if (network == null) {
            return 0;
        }
        if (transactionTemplate != null) {
            Integer count = transactionTemplate.execute(status -> doPersistBatchAndAdvanceCheckpoint(network, transfers, newCheckpoint));
            return count != null ? count : 0;
        }
        return doPersistBatchAndAdvanceCheckpoint(network, transfers, newCheckpoint);
    }

    protected int doPersistBatchAndAdvanceCheckpoint(UsdtNetwork network, List<IncomingUsdtTx> transfers, Long newCheckpoint) {
        // Khóa dòng config để tuần tự hóa ingestion giữa các instance khi deploy rolling
        UsdtPaymentConfig lockedConfig = configRepository.findFirstForUpdate().orElse(null);

        int inserted = 0;
        if (transfers != null && !transfers.isEmpty()) {
            LocalDateTime now = LocalDateTime.now();
            ZoneId zone = ZoneId.systemDefault();
            for (IncomingUsdtTx tx : transfers) {
                if (tx == null || tx.txHash() == null || tx.txHash().isBlank() || tx.amountUsdt() == null) {
                    continue;
                }
                if (inboxRepository.existsByEventId(tx.txHash())) {
                    continue;
                }
                LocalDateTime txTime = tx.timestamp() != null
                        ? LocalDateTime.ofInstant(tx.timestamp(), zone)
                        : now;
                String note = tx.note();
                if (note != null && note.length() > 255) {
                    note = note.substring(0, 255);
                }

                UsdtIncomingTx inboxItem = UsdtIncomingTx.builder()
                        .eventId(tx.txHash())
                        .rawTxHash(tx.rawTxHash() != null ? tx.rawTxHash() : tx.txHash())
                        .network(network.getCode())
                        .amountUsdt(tx.amountUsdt())
                        .txTimestamp(txTime)
                        .blockNumber(tx.blockNumber())
                        .payerNote(note)
                        .status("NEW")
                        .retryCount(0)
                        .nextAttemptAt(now)
                        .build();
                inboxRepository.saveAndFlush(inboxItem);
                inserted++;
            }
        }

        if (lockedConfig != null && newCheckpoint != null && newCheckpoint > 0L) {
            boolean updated = switch (network) {
                case BEP20 -> {
                    if (lockedConfig.getBep20LastScannedBlock() == null
                            || newCheckpoint > lockedConfig.getBep20LastScannedBlock()) {
                        lockedConfig.setBep20LastScannedBlock(newCheckpoint);
                        yield true;
                    }
                    yield false;
                }
                case TRC20 -> {
                    if (lockedConfig.getTrc20LastScannedTs() == null
                            || newCheckpoint > lockedConfig.getTrc20LastScannedTs()) {
                        lockedConfig.setTrc20LastScannedTs(newCheckpoint);
                        yield true;
                    }
                    yield false;
                }
                case BINANCE -> {
                    if (lockedConfig.getBinanceLastScannedTs() == null
                            || newCheckpoint > lockedConfig.getBinanceLastScannedTs()) {
                        lockedConfig.setBinanceLastScannedTs(newCheckpoint);
                        yield true;
                    }
                    yield false;
                }
            };
            if (updated) {
                configRepository.saveAndFlush(lockedConfig);
            }
        }
        return inserted;
    }

    private Instant findEarliestPendingCreatedAt(UsdtNetwork network) {
        List<UsdtPaymentRequest> pending = requestRepository.findByStatusAndNetworkOrderByCreatedAtAsc("PENDING", network.getCode());
        if (pending.isEmpty()) {
            return null;
        }
        LocalDateTime earliest = pending.get(0).getCreatedAt();
        return earliest != null ? earliest.atZone(ZoneId.systemDefault()).toInstant() : null;
    }
}
