package com.botshop.crypto.service;

import com.botshop.crypto.entity.UsdtIncomingTx;
import com.botshop.crypto.entity.UsdtPaymentRequest;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.repository.UsdtIncomingTxRepository;
import com.botshop.crypto.repository.UsdtPaymentRequestRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Giai đoạn 2 (Matching Worker): Đọc độc lập từ `usdt_incoming_tx_inbox` theo lô (batch + lease),
 * đối soát với đơn `PENDING` và đơn cũ (`EXPIRED` / `MANUALLY_CONFIRMED` trong cửa sổ 7 ngày),
 * thực hiện cộng tiền / xác nhận đơn nguyên tử hoặc đẩy sang `REVIEW_REQUIRED` kèm retry backoff khi lỗi tạm thời.
 */
@Slf4j
@Service
public class UsdtInboxMatchingWorker {

    public static final int BATCH_SIZE = 20;
    public static final int MAX_BATCHES_PER_TICK = 10;
    public static final int MAX_RETRIES = 5;
    private static final int CANDIDATE_PAGE_LIMIT = 500;
    private static final long RECONCILIATION_LOOKBACK_DAYS = 7L;
    private static final List<String> RECOVERY_STATUSES = List.of("EXPIRED", "MANUALLY_CONFIRMED");

    private record CandidateMatch(UsdtPaymentRequest request, UsdtPaymentService.MatchKind kind) {}

    private final UsdtIncomingTxRepository inboxRepository;
    private final UsdtPaymentRequestRepository requestRepository;
    private final UsdtPaymentService paymentService;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public UsdtInboxMatchingWorker(
            UsdtIncomingTxRepository inboxRepository,
            UsdtPaymentRequestRepository requestRepository,
            UsdtPaymentService paymentService,
            PlatformTransactionManager transactionManager
    ) {
        this.inboxRepository = inboxRepository;
        this.requestRepository = requestRepository;
        this.paymentService = paymentService;
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
    }

    public int processPendingInbox() {
        int totalProcessed = 0;
        for (int batchIdx = 0; batchIdx < MAX_BATCHES_PER_TICK; batchIdx++) {
            String lockToken = UUID.randomUUID().toString();
            List<Long> claimedIds = claimBatch(lockToken);
            if (claimedIds.isEmpty()) {
                break;
            }
            for (Long inboxId : claimedIds) {
                try {
                    boolean handled = processClaimedItemInTx(inboxId, lockToken);
                    if (handled) {
                        totalProcessed++;
                    }
                } catch (DataIntegrityViolationException dup) {
                    log.info("Inbox USDT #{} gặp va chạm đồng thời, tự động thu hồi/đánh dấu an toàn.", inboxId);
                    markRetryOrFailed(inboxId, lockToken, "Concurrent constraint conflict: " + dup.getMessage());
                } catch (Exception ex) {
                    log.error("Lỗi xử lý Inbox USDT #{}: {}", inboxId, ex.getMessage(), ex);
                    markRetryOrFailed(inboxId, lockToken, ex.getMessage());
                }
            }
            if (claimedIds.size() < BATCH_SIZE) {
                break;
            }
        }
        return totalProcessed;
    }

    protected List<Long> claimBatch(String lockToken) {
        if (transactionTemplate != null) {
            List<Long> ids = transactionTemplate.execute(status -> doClaimBatch(lockToken));
            return ids != null ? ids : List.of();
        }
        return doClaimBatch(lockToken);
    }

    private List<Long> doClaimBatch(String lockToken) {
        LocalDateTime now = LocalDateTime.now();
        List<UsdtIncomingTx> claimable = inboxRepository.findClaimableForUpdate(now, PageRequest.of(0, BATCH_SIZE));
        if (claimable.isEmpty()) {
            return List.of();
        }
        LocalDateTime leaseUntil = now.plusMinutes(2);
        List<Long> ids = new ArrayList<>(claimable.size());
        for (UsdtIncomingTx item : claimable) {
            item.setStatus("PROCESSING");
            item.setLockToken(lockToken);
            item.setLockedUntil(leaseUntil);
            ids.add(item.getId());
        }
        inboxRepository.saveAllAndFlush(claimable);
        return ids;
    }

    protected boolean processClaimedItemInTx(Long inboxId, String lockToken) {
        if (transactionTemplate != null) {
            Boolean res = transactionTemplate.execute(status -> doProcessClaimedItem(inboxId, lockToken));
            return Boolean.TRUE.equals(res);
        }
        return doProcessClaimedItem(inboxId, lockToken);
    }

    private boolean doProcessClaimedItem(Long inboxId, String lockToken) {
        UsdtIncomingTx inbox = inboxRepository.findByIdForUpdate(inboxId).orElse(null);
        if (inbox == null || !"PROCESSING".equals(inbox.getStatus()) || !Objects.equals(lockToken, inbox.getLockToken())) {
            return false;
        }

        UsdtNetwork network = UsdtNetwork.fromCode(inbox.getNetwork());
        if (network == null) {
            inbox.setStatus("FAILED");
            inbox.setLastError("Invalid network: " + inbox.getNetwork());
            clearLock(inbox);
            inboxRepository.save(inbox);
            return false;
        }

        Instant txInstant = inbox.getTxTimestamp() != null
                ? inbox.getTxTimestamp().atZone(ZoneId.systemDefault()).toInstant()
                : Instant.now();
        IncomingUsdtTx tx = new IncomingUsdtTx(
                inbox.getEventId(),
                inbox.getRawTxHash(),
                network,
                inbox.getAmountUsdt(),
                txInstant,
                inbox.getPayerNote(),
                inbox.getBlockNumber()
        );

        // Idempotency: nếu giao dịch này đã được gắn vào request hoặc bảng webhook event trước đó
        if (paymentService.isTransactionAlreadyRecorded(network, tx.txHash())) {
            inbox.setStatus("SETTLED");
            clearLock(inbox);
            inboxRepository.save(inbox);
            return true;
        }

        LocalDateTime txRefTime = inbox.getTxTimestamp() != null ? inbox.getTxTimestamp() : LocalDateTime.now();
        LocalDateTime candidateCutoff = txRefTime.minusDays(RECONCILIATION_LOOKBACK_DAYS);
        List<UsdtPaymentRequest> candidates = requestRepository.findMatchCandidatesForNetwork(
                network.getCode(), RECOVERY_STATUSES, candidateCutoff, PageRequest.of(0, CANDIDATE_PAGE_LIMIT));

        List<CandidateMatch> matches = findAllMatchingCandidates(candidates, tx);

        if (matches.size() > 1) {
            String candidateCodes = matches.stream()
                    .map(m -> m.request().getOrderCode() != null ? m.request().getOrderCode() : m.request().getRequestCode())
                    .collect(Collectors.joining(", "));
            log.warn("Phát hiện {} yêu cầu USDT cùng khớp giao dịch {} ({} USDT): {}. Chuyển sang REVIEW_REQUIRED.",
                    matches.size(), tx.txHash(), tx.amountUsdt(), candidateCodes);
            paymentService.recordManualReviewEvent(
                    network,
                    tx,
                    "AMBIGUOUS_USDT_OWNER",
                    matches.get(0).request().getOrderCode(),
                    "Có " + matches.size() + " yêu cầu cùng khớp số tiền (" + candidateCodes + "), cần Admin xác minh chủ sở hữu"
            );
            inbox.setStatus("REVIEW_REQUIRED");
            inbox.setLastError("AMBIGUOUS_USDT_OWNER: " + candidateCodes);
            clearLock(inbox);
            inboxRepository.save(inbox);
            return true;
        }

        if (matches.isEmpty()) {
            // Không bỏ qua bất kỳ giao dịch nào chuyển vào ví (kể cả khi không có đơn PENDING)!
            paymentService.recordManualReviewEvent(
                    network,
                    tx,
                    "UNMATCHED_USDT_TRANSFER",
                    null,
                    "Giao dịch đến ví không khớp với yêu cầu đang mở/gần đây (có thể khách chuyển trực tiếp, sai số lẻ hoặc quá hạn lâu)"
            );
            inbox.setStatus("REVIEW_REQUIRED");
            inbox.setLastError("UNMATCHED_USDT_TRANSFER");
            clearLock(inbox);
            inboxRepository.save(inbox);
            return true;
        }

        CandidateMatch uniqueMatch = matches.get(0);
        boolean settled = paymentService.settleMatchedTransaction(uniqueMatch.request().getId(), tx, uniqueMatch.kind());
        if (settled) {
            inbox.setStatus("SETTLED");
            inbox.setMatchedRequestId(uniqueMatch.request().getId());
            inbox.setMatchedOrderCode(uniqueMatch.request().getOrderCode());
            inbox.setLastError(null);
            clearLock(inbox);
            inboxRepository.save(inbox);
            log.info("Khớp và xử lý thành công giao dịch USDT từ Inbox: requestCode={}, network={}, kind={}, amount={}, eventId={}",
                    uniqueMatch.request().getRequestCode(), network, uniqueMatch.kind(), tx.amountUsdt(), tx.txHash());
            return true;
        }

        inbox.setStatus("REVIEW_REQUIRED");
        inbox.setMatchedRequestId(uniqueMatch.request().getId());
        inbox.setMatchedOrderCode(uniqueMatch.request().getOrderCode());
        inbox.setLastError("REQUEST_NOT_SETTLEABLE_STATUS_" + uniqueMatch.request().getStatus());
        clearLock(inbox);
        inboxRepository.save(inbox);
        return false;
    }

    private void markRetryOrFailed(Long inboxId, String lockToken, String errorMessage) {
        if (transactionTemplate != null) {
            transactionTemplate.executeWithoutResult(status -> doMarkRetryOrFailed(inboxId, lockToken, errorMessage));
        } else {
            doMarkRetryOrFailed(inboxId, lockToken, errorMessage);
        }
    }

    private void doMarkRetryOrFailed(Long inboxId, String lockToken, String errorMessage) {
        UsdtIncomingTx inbox = inboxRepository.findByIdForUpdate(inboxId).orElse(null);
        if (inbox == null || !"PROCESSING".equals(inbox.getStatus()) || !Objects.equals(lockToken, inbox.getLockToken())) {
            return;
        }
        int nextRetry = (inbox.getRetryCount() != null ? inbox.getRetryCount() : 0) + 1;
        inbox.setRetryCount(nextRetry);
        inbox.setLastError(errorMessage);
        clearLock(inbox);

        if (nextRetry >= MAX_RETRIES) {
            inbox.setStatus("FAILED");
            UsdtNetwork net = UsdtNetwork.fromCode(inbox.getNetwork());
            if (net != null) {
                IncomingUsdtTx failedTx = new IncomingUsdtTx(
                        inbox.getEventId(),
                        inbox.getRawTxHash(),
                        net,
                        inbox.getAmountUsdt(),
                        inbox.getTxTimestamp() != null ? inbox.getTxTimestamp().atZone(ZoneId.systemDefault()).toInstant() : Instant.now(),
                        inbox.getPayerNote(),
                        inbox.getBlockNumber()
                );
                paymentService.recordManualReviewEvent(
                        net, failedTx, "INBOX_SETTLEMENT_FAILED", null,
                        "Xử lý tự động thất bại sau " + MAX_RETRIES + " lần thử: " + errorMessage);
            }
        } else {
            long delaySec = Math.min(600L, (long) (10 * Math.pow(3, nextRetry - 1)));
            inbox.setStatus("NEW");
            inbox.setNextAttemptAt(LocalDateTime.now().plusSeconds(delaySec));
        }
        inboxRepository.save(inbox);
    }

    private static List<CandidateMatch> findAllMatchingCandidates(List<UsdtPaymentRequest> requests, IncomingUsdtTx tx) {
        List<CandidateMatch> matches = new ArrayList<>();
        Set<Long> matchedRequestIds = new HashSet<>();
        for (UsdtPaymentRequest req : requests) {
            UsdtPaymentService.MatchKind kind = UsdtPaymentService.evaluateMatch(req, tx);
            if (kind != UsdtPaymentService.MatchKind.NONE && matchedRequestIds.add(req.getId())) {
                matches.add(new CandidateMatch(req, kind));
            }
        }
        if (matches.size() > 1) {
            long distinctCustomers = matches.stream()
                    .map(m -> m.request().getCustomerTelegramId())
                    .distinct()
                    .count();
            if (distinctCustomers == 1L) {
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

    private static void clearLock(UsdtIncomingTx inbox) {
        inbox.setLockToken(null);
        inbox.setLockedUntil(null);
    }
}
