package com.botshop.supplier.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RoboticvnApiClientRateLimiterTest {

    @Test
    void priorityQuotasProtectHighPriorityOrdersFromBackgroundTraffic() {
        RoboticvnApiClient.PriorityRateLimiter limiter = new RoboticvnApiClient.PriorityRateLimiter();
        long t0 = 1_000_000L;

        // Tác vụ nền (sync/catalog) bị chặn ở mức 70 req/phút để chừa 50 req/phút dưới ngưỡng 120 của Roboticvn
        for (int i = 0; i < RoboticvnApiClient.LIMIT_BACKGROUND_PER_MIN; i++) {
            assertTrue(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.BACKGROUND, t0 + i));
        }
        assertFalse(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.BACKGROUND, t0 + 100));

        // NORMAL (xem sản phẩm trên bot) vẫn được phép tới 85 req/phút
        for (int i = RoboticvnApiClient.LIMIT_BACKGROUND_PER_MIN; i < RoboticvnApiClient.LIMIT_NORMAL_PER_MIN; i++) {
            assertTrue(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.NORMAL, t0 + 200 + i));
        }
        assertFalse(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.NORMAL, t0 + 500));

        // HIGH (đơn mua thật: /quote, /orders, /delivery) vẫn chạy thông suốt tới 105 req/phút
        for (int i = RoboticvnApiClient.LIMIT_NORMAL_PER_MIN; i < RoboticvnApiClient.LIMIT_HIGH_PER_MIN; i++) {
            assertTrue(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.HIGH, t0 + 600 + i));
        }
        assertFalse(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.HIGH, t0 + 1000));

        // Sau 60 giây cửa sổ trượt tự giải phóng hoàn toàn
        assertTrue(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.BACKGROUND, t0 + 62_000L));
        assertEquals(1, limiter.currentWindowCount(t0 + 62_000L));
    }

    @Test
    void retryAfterCooldownPausesBackgroundWhileAllowingHighPriorityOrders() {
        RoboticvnApiClient.PriorityRateLimiter limiter = new RoboticvnApiClient.PriorityRateLimiter();
        long t0 = 2_000_000L;

        limiter.recordRateLimited(t0, 15L);

        assertFalse(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.BACKGROUND, t0 + 5_000L));
        assertFalse(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.NORMAL, t0 + 5_000L));
        assertTrue(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.HIGH, t0 + 5_000L));

        // Sau khi hết 15s cooldown -> BACKGROUND chạy lại bình thường
        assertTrue(limiter.tryAcquire(RoboticvnApiClient.RequestPriority.BACKGROUND, t0 + 15_001L));
    }
}
