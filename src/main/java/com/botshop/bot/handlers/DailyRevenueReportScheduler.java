package com.botshop.bot.handlers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tự động gửi tổng kết doanh thu cuối ngày (23:55 giờ Việt Nam) vào Group 3 (Biến động tiền / Doanh thu).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyRevenueReportScheduler {

    private final AdminGroupCommandHandler adminGroupCommandHandler;

    @Scheduled(cron = "${app.revenue-report.daily-cron:0 55 23 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void sendEndOfDaySummary() {
        try {
            adminGroupCommandHandler.sendDailySummaryToWalletGroup();
        } catch (Exception ex) {
            log.warn("Lỗi gửi báo cáo tổng kết doanh thu cuối ngày: {}", ex.getMessage());
        }
    }
}
