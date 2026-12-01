package com.botshop.crypto.service;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.entity.UsdtPaymentRequest;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.repository.UsdtPaymentRequestRepository;
import com.botshop.crypto.scanner.Bep20UsdtScanner;
import com.botshop.crypto.scanner.BinancePayScanner;
import com.botshop.crypto.scanner.Trc20UsdtScanner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Scheduler quét giao dịch USDT thông minh:
 * - Nếu KHÔNG có yêu cầu USDT nào đang PENDING -> bỏ qua ngay (0 HTTP call, 0% CPU/RAM).
 * - Chỉ quét đúng mạng (BEP20 / TRC20 / BINANCE) đang có giao dịch chờ thanh toán.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UsdtPaymentPollingScheduler {

    private final UsdtPaymentRequestRepository requestRepository;
    private final UsdtPaymentService paymentService;
    private final Bep20UsdtScanner bep20Scanner;
    private final Trc20UsdtScanner trc20Scanner;
    private final BinancePayScanner binanceScanner;

    @Scheduled(fixedDelayString = "${app.usdt.poll-interval-ms:15000}", initialDelay = 25000)
    public void pollPendingUsdtPayments() {
        try {
            // 1. Nếu không có yêu cầu nào đang chờ -> không gọi RPC/API (0% CPU/RAM)
            if (!requestRepository.existsByStatus("PENDING")) {
                return;
            }

            UsdtPaymentConfig config = paymentService.getActiveConfig();
            if (config != null && Boolean.TRUE.equals(config.getIsEnabled())) {
                List<UsdtPaymentRequest> pendingAll = requestRepository.findByStatusOrderByCreatedAtAsc("PENDING");
                Map<UsdtNetwork, List<UsdtPaymentRequest>> byNetwork = new EnumMap<>(UsdtNetwork.class);
                for (UsdtPaymentRequest req : pendingAll) {
                    UsdtNetwork net = UsdtNetwork.fromCode(req.getNetwork());
                    if (net != null) {
                        byNetwork.computeIfAbsent(net, k -> new ArrayList<>()).add(req);
                    }
                }

                // 2. Quét & khớp giao dịch TRƯỚC khi dọn đơn hết hạn để không bỏ sót giao dịch gửi sát phút cuối
                for (Map.Entry<UsdtNetwork, List<UsdtPaymentRequest>> entry : byNetwork.entrySet()) {
                    UsdtNetwork network = entry.getKey();
                    List<UsdtPaymentRequest> requests = entry.getValue();
                    List<IncomingUsdtTx> txs = fetchByNetwork(network, config);
                    if (txs.isEmpty()) {
                        continue;
                    }

                    for (IncomingUsdtTx tx : txs) {
                        if (requestRepository.existsByTxHash(tx.txHash())) {
                            continue;
                        }
                        for (UsdtPaymentRequest req : requests) {
                            if (UsdtPaymentService.matches(req, tx)) {
                                try {
                                    boolean settled = paymentService.settleMatchedTransaction(req.getId(), tx);
                                    if (settled) {
                                        log.info("Khớp và xử lý thành công giao dịch USDT: requestCode={}, network={}, amount={}, txHash={}",
                                                req.getRequestCode(), network, tx.amountUsdt(), tx.txHash());
                                        break;
                                    }
                                } catch (Exception e) {
                                    log.error("Lỗi xử lý giao dịch USDT đã khớp (requestCode={}, txHash={}): {}",
                                            req.getRequestCode(), tx.txHash(), e.getMessage(), e);
                                }
                            }
                        }
                    }
                }
            }

            // 3. Dọn các yêu cầu đã quá hạn (sau khi đã thử khớp lượt cuối)
            paymentService.expireOverdueRequests();
        } catch (Exception e) {
            log.warn("Lỗi vòng quét USDT: {}", e.getMessage());
        }
    }

    private List<IncomingUsdtTx> fetchByNetwork(UsdtNetwork network, UsdtPaymentConfig config) {
        return switch (network) {
            case BEP20 -> bep20Scanner.fetchIncomingTransfers(config);
            case TRC20 -> trc20Scanner.fetchIncomingTransfers(config);
            case BINANCE -> binanceScanner.fetchIncomingTransfers(config);
        };
    }
}
