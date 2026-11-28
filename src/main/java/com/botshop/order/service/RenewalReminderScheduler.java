package com.botshop.order.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Định kỳ mỗi 30 phút quét các ghế ChatGPT Business và đơn hàng có thời hạn sắp hết hạn
 * để gửi cảnh báo về Group 4 (Đơn hàng cần gia hạn).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RenewalReminderScheduler {

    private final RenewalReminderService renewalReminderService;

    @Scheduled(
            fixedDelayString = "${app.renewal.scan-interval-ms:1800000}",
            initialDelayString = "${app.renewal.initial-delay-ms:120000}"
    )
    public void scheduledScan() {
        try {
            RenewalReminderService.ScanSummary summary = renewalReminderService.scanAndNotify(false);
            if (summary.alertsSent() > 0) {
                log.info("RenewalReminderScheduler: {}", summary.message());
            }
        } catch (Exception ex) {
            log.warn("RenewalReminderScheduler gặp lỗi khi quét đơn cần gia hạn: {}", ex.getMessage());
        }
    }
}
