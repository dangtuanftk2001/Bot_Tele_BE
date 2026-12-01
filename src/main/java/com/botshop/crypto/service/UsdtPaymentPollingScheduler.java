package com.botshop.crypto.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Điều phối hai pha tách rời nhau:
 * 1. Ingestion (`UsdtBlockchainIngestionService`): Quét các cổng USDT bật và lưu vào Inbox trước khi nâng checkpoint.
 * 2. Matching Worker (`UsdtInboxMatchingWorker`): Xử lý các giao dịch từ Inbox (hỗ trợ retry độc lập, không phụ thuộc checkpoint).
 */
@Slf4j
@Component
public class UsdtPaymentPollingScheduler {

    private final UsdtBlockchainIngestionService ingestionService;
    private final UsdtInboxMatchingWorker matchingWorker;
    private final UsdtPaymentService paymentService;

    @Autowired
    public UsdtPaymentPollingScheduler(
            UsdtBlockchainIngestionService ingestionService,
            UsdtInboxMatchingWorker matchingWorker,
            UsdtPaymentService paymentService
    ) {
        this.ingestionService = ingestionService;
        this.matchingWorker = matchingWorker;
        this.paymentService = paymentService;
    }

    @Scheduled(fixedDelayString = "${app.usdt.poll-interval-ms:25000}", initialDelay = 15000)
    public void pollPendingUsdtPayments() {
        try {
            ingestionService.ingestEnabledNetworks();
        } catch (Exception e) {
            log.warn("Lỗi vòng quét blockchain USDT (Ingestion): {}", e.getMessage());
        }

        try {
            matchingWorker.processPendingInbox();
        } catch (Exception e) {
            log.warn("Lỗi vòng đối soát Inbox USDT (Matching): {}", e.getMessage());
        }

        try {
            paymentService.expireOverdueRequests();
        } catch (Exception e) {
            log.warn("Lỗi hủy yêu cầu USDT quá hạn: {}", e.getMessage());
        }
    }
}
