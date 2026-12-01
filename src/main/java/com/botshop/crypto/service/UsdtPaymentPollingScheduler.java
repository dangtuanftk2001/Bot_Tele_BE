package com.botshop.crypto.service;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.entity.UsdtPaymentRequest;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.repository.UsdtPaymentRequestRepository;
import com.botshop.crypto.scanner.Bep20UsdtScanner;
import com.botshop.crypto.scanner.BinancePayScanner;
import com.botshop.crypto.scanner.Trc20UsdtScanner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Scheduler quét giao dịch USDT với cơ chế:
 * - Lưu checkpoint bền vững (block/timestamp) chống bỏ sót khi server downtime > 45 phút (tối đa 24h).
 * - Kiểm tra chủ sở hữu duy nhất: nếu >= 2 ứng viên cùng khớp 1 giao dịch -> chuyển REVIEW_REQUIRED, KHÔNG cộng nhầm.
 * - Nếu nhận giao dịch USDT mới trong cửa sổ hoạt động nhưng không khớp đơn nào (khách quên số lẻ / lệch phí rút sàn)
 *   -> đẩy vào bảng đối soát thủ công (PaymentWebhookEvent REVIEW_REQUIRED).
 */
@Slf4j
@Component
public class UsdtPaymentPollingScheduler {

    private static final long LATE_RECOVERY_WINDOW_MINUTES = 1440L; // 24 giờ phục hồi sau downtime dài

    private record CandidateMatch(UsdtPaymentRequest request, UsdtPaymentService.MatchKind kind) {}

    private final UsdtPaymentRequestRepository requestRepository;
    private final UsdtPaymentService paymentService;
    private final UsdtPaymentConfigService configService;
    private final Bep20UsdtScanner bep20Scanner;
    private final Trc20UsdtScanner trc20Scanner;
    private final BinancePayScanner binanceScanner;

    public UsdtPaymentPollingScheduler(
            UsdtPaymentRequestRepository requestRepository,
            UsdtPaymentService paymentService,
            Bep20UsdtScanner bep20Scanner,
            Trc20UsdtScanner trc20Scanner,
            BinancePayScanner binanceScanner
    ) {
        this(requestRepository, paymentService, null, bep20Scanner, trc20Scanner, binanceScanner);
    }

    @Autowired
    public UsdtPaymentPollingScheduler(
            UsdtPaymentRequestRepository requestRepository,
            UsdtPaymentService paymentService,
            @Autowired(required = false) UsdtPaymentConfigService configService,
            Bep20UsdtScanner bep20Scanner,
            Trc20UsdtScanner trc20Scanner,
            BinancePayScanner binanceScanner
    ) {
        this.requestRepository = requestRepository;
        this.paymentService = paymentService;
        this.configService = configService;
        this.bep20Scanner = bep20Scanner;
        this.trc20Scanner = trc20Scanner;
        this.binanceScanner = binanceScanner;
    }

    @Scheduled(fixedDelayString = "${app.usdt.poll-interval-ms:15000}", initialDelay = 15000)
    public void pollPendingUsdtPayments() {
        try {
            LocalDateTime recoveryCutoff = LocalDateTime.now().minusMinutes(LATE_RECOVERY_WINDOW_MINUTES);
            List<UsdtPaymentRequest> pendingAll = requestRepository.findByStatusOrderByCreatedAtAsc("PENDING");
            List<UsdtPaymentRequest> recentExpired = requestRepository
                    .findByStatusAndExpiresAtAfterOrderByCreatedAtAsc("EXPIRED", recoveryCutoff)
                    .stream()
                    .filter(r -> r.getTxHash() == null || r.getTxHash().isBlank())
                    .toList();
            List<UsdtPaymentRequest> recentManual = requestRepository
                    .findByStatusAndExpiresAtAfterOrderByCreatedAtAsc("MANUALLY_CONFIRMED", recoveryCutoff)
                    .stream()
                    .filter(r -> r.getTxHash() == null || r.getTxHash().isBlank())
                    .toList();

            if (pendingAll.isEmpty() && recentExpired.isEmpty() && recentManual.isEmpty()) {
                return;
            }

            UsdtPaymentConfig config = paymentService.getActiveConfig();
            if (config != null && Boolean.TRUE.equals(config.getIsEnabled())) {
                List<UsdtPaymentRequest> candidates = new ArrayList<>(
                        pendingAll.size() + recentExpired.size() + recentManual.size());
                candidates.addAll(pendingAll);
                candidates.addAll(recentExpired);
                candidates.addAll(recentManual);

                Map<UsdtNetwork, List<UsdtPaymentRequest>> byNetwork = new EnumMap<>(UsdtNetwork.class);
                for (UsdtPaymentRequest req : candidates) {
                    UsdtNetwork net = UsdtNetwork.fromCode(req.getNetwork());
                    if (net != null) {
                        byNetwork.computeIfAbsent(net, k -> new ArrayList<>()).add(req);
                    }
                }

                for (Map.Entry<UsdtNetwork, List<UsdtPaymentRequest>> entry : byNetwork.entrySet()) {
                    UsdtNetwork network = entry.getKey();
                    List<UsdtPaymentRequest> requests = entry.getValue();
                    Instant earliestCreated = resolveEarliestCreatedAt(requests);
                    ScanBatch batch = scanByNetwork(network, config, earliestCreated);

                    for (IncomingUsdtTx tx : batch.transfers()) {
                        if (paymentService.isTransactionAlreadyRecorded(network, tx.txHash())) {
                            continue;
                        }

                        List<CandidateMatch> matches = findAllMatchingCandidates(requests, tx);

                        if (matches.size() > 1) {
                            // CẢNH BÁO AN TOÀN: >= 2 yêu cầu cùng khớp số tiền -> KHÔNG TỰ ĐỘNG CỘNG TIỀN!
                            String candidateCodes = matches.stream()
                                    .map(m -> m.request().getOrderCode() != null ? m.request().getOrderCode() : m.request().getRequestCode())
                                    .collect(java.util.stream.Collectors.joining(", "));
                            log.warn("Phát hiện {} yêu cầu USDT cùng khớp giao dịch {} ({} USDT): {}. Chuyển sang REVIEW_REQUIRED.",
                                    matches.size(), tx.txHash(), tx.amountUsdt(), candidateCodes);
                            paymentService.recordManualReviewEvent(
                                    network,
                                    tx,
                                    "AMBIGUOUS_USDT_OWNER",
                                    matches.get(0).request().getOrderCode(),
                                    "Có " + matches.size() + " yêu cầu cùng khớp số tiền (" + candidateCodes + "), cần Admin xác minh chủ sở hữu"
                            );
                            continue;
                        }

                        if (matches.isEmpty()) {
                            // Nếu giao dịch phát sinh TRONG thời gian đang có yêu cầu chờ của shop (khách quên ghi số lẻ / lệch phí rút sàn)
                            // -> lưu vào đối soát thủ công để không bỏ sót tiền của khách và không cộng bừa
                            if (earliestCreated != null && tx.timestamp() != null
                                    && !tx.timestamp().isBefore(earliestCreated.minusSeconds(60))) {
                                paymentService.recordManualReviewEvent(
                                        network,
                                        tx,
                                        "UNMATCHED_USDT_TRANSFER",
                                        null,
                                        "Không khớp số tiền định danh với đơn đang chờ (khách chuyển sai số lẻ hoặc bị trừ phí rút sàn)"
                                );
                            }
                            continue;
                        }

                        CandidateMatch uniqueMatch = matches.get(0);
                        try {
                            boolean settled = paymentService.settleMatchedTransaction(
                                    uniqueMatch.request().getId(), tx, uniqueMatch.kind());
                            if (settled) {
                                log.info("Khớp và xử lý thành công giao dịch USDT: requestCode={}, network={}, kind={}, amount={}, eventId={}",
                                        uniqueMatch.request().getRequestCode(), network, uniqueMatch.kind(), tx.amountUsdt(), tx.txHash());
                            }
                        } catch (DataIntegrityViolationException dup) {
                            log.info("Giao dịch USDT {} đã được instance khác xử lý đồng thời, bỏ qua an toàn.", tx.txHash());
                        } catch (Exception e) {
                            log.error("Lỗi xử lý giao dịch USDT đã khớp (requestCode={}, eventId={}): {}",
                                    uniqueMatch.request().getRequestCode(), tx.txHash(), e.getMessage(), e);
                        }
                    }

                    if (configService != null && batch.newCheckpoint() != null) {
                        configService.updateScanCheckpoint(network, batch.newCheckpoint());
                    }
                }
            }

            paymentService.expireOverdueRequests();
        } catch (Exception e) {
            log.warn("Lỗi vòng quét USDT: {}", e.getMessage());
        }
    }

    private List<CandidateMatch> findAllMatchingCandidates(List<UsdtPaymentRequest> requests, IncomingUsdtTx tx) {
        List<CandidateMatch> matches = new ArrayList<>();
        Set<Long> matchedRequestIds = new HashSet<>();
        for (UsdtPaymentRequest req : requests) {
            UsdtPaymentService.MatchKind kind = UsdtPaymentService.evaluateMatch(req, tx);
            if (kind != UsdtPaymentService.MatchKind.NONE && matchedRequestIds.add(req.getId())) {
                matches.add(new CandidateMatch(req, kind));
            }
        }
        // Nếu có đúng 1 đơn PENDING khớp chính xác và các đơn còn lại chỉ là EXPIRED cũ hơn -> ưu tiên vẫn CẤM tự đoán nếu khác khách hàng!
        if (matches.size() > 1) {
            long distinctCustomers = matches.stream()
                    .map(m -> m.request().getCustomerTelegramId())
                    .distinct()
                    .count();
            if (distinctCustomers == 1L) {
                // Cùng 1 khách hàng tạo lại đơn cùng số tiền: ưu tiên đơn PENDING mới nhất của chính khách đó
                Optional<CandidateMatch> activePending = matches.stream()
                        .filter(m -> "PENDING".equals(m.request().getStatus()))
                        .findFirst();
                if (activePending.isPresent()) {
                    return List.of(activePending.get());
                }
            }
        }
        return matches;
    }

    private Instant resolveEarliestCreatedAt(List<UsdtPaymentRequest> requests) {
        LocalDateTime earliest = null;
        for (UsdtPaymentRequest r : requests) {
            if (r.getCreatedAt() != null && (earliest == null || r.getCreatedAt().isBefore(earliest))) {
                earliest = r.getCreatedAt();
            }
        }
        return earliest != null ? earliest.atZone(ZoneId.systemDefault()).toInstant() : null;
    }

    private record ScanBatch(List<IncomingUsdtTx> transfers, Long newCheckpoint) {}

    private ScanBatch scanByNetwork(UsdtNetwork network, UsdtPaymentConfig config, Instant earliestCreated) {
        return switch (network) {
            case BEP20 -> {
                Bep20UsdtScanner.Bep20ScanResult res = bep20Scanner.scanIncomingTransfers(config, earliestCreated);
                yield new ScanBatch(res.transfers(), res.lastSafeBlock());
            }
            case TRC20 -> {
                Trc20UsdtScanner.Trc20ScanResult res = trc20Scanner.scanIncomingTransfers(config);
                yield new ScanBatch(res.transfers(), res.maxTimestampMs());
            }
            case BINANCE -> {
                BinancePayScanner.BinanceScanResult res = binanceScanner.scanIncomingTransfers(config);
                yield new ScanBatch(res.transfers(), res.maxTimestampMs());
            }
        };
    }
}
