package com.botshop.common.security;

import com.botshop.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class SensitiveActionRateLimiterTest {

    private MutableClock clock;
    private SensitiveActionRateLimiter rateLimiter;

    private static class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant initial) {
            this.instant = initial;
        }

        void advance(Duration duration) {
            this.instant = this.instant.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-08-19T20:00:00Z"));
        rateLimiter = new SensitiveActionRateLimiter(clock);
    }

    @Test
    void wrongPassword_shouldIncrementCounterAndAllowUntil5thFailure() {
        for (int i = 0; i < 5; i++) {
            assertDoesNotThrow(() -> rateLimiter.checkAllowed("admin"));
            rateLimiter.recordFailedAttempt("admin");
        }
    }

    @Test
    void afterFiveFailedAttempts_nextAttemptShouldBeBlocked() {
        for (int i = 0; i < 5; i++) {
            rateLimiter.recordFailedAttempt("admin");
        }

        BusinessException ex = assertThrows(BusinessException.class, () ->
                rateLimiter.checkAllowed("admin"));
        assertTrue(ex.getMessage().contains("tạm khóa trong 10 phút"));
    }

    @Test
    void successfulVerification_shouldResetCounter() {
        for (int i = 0; i < 4; i++) {
            rateLimiter.recordFailedAttempt("admin");
        }
        rateLimiter.reset("admin");

        assertDoesNotThrow(() -> rateLimiter.checkAllowed("admin"));
    }

    @Test
    void exactlyTenMinutes_shouldExpireLock() {
        for (int i = 0; i < 5; i++) {
            rateLimiter.recordFailedAttempt("admin");
        }

        // Tịnh tiến đúng 10 phút
        clock.advance(Duration.ofMinutes(10));

        assertDoesNotThrow(() -> rateLimiter.checkAllowed("admin"));

        rateLimiter.recordFailedAttempt("admin");

        // Lần sai mới này là lần 1 của chu kỳ mới, không bị khóa
        assertDoesNotThrow(() -> rateLimiter.checkAllowed("admin"));
    }

    @Test
    void expiredLock_shouldAllowAttemptAgain() {
        for (int i = 0; i < 5; i++) {
            rateLimiter.recordFailedAttempt("admin");
        }

        // Tịnh tiến 11 phút (đã hết hạn)
        clock.advance(Duration.ofMinutes(11));

        assertDoesNotThrow(() -> rateLimiter.checkAllowed("admin"));
    }

    @Test
    void differentUsers_shouldHaveIndependentCounters() {
        for (int i = 0; i < 5; i++) {
            rateLimiter.recordFailedAttempt("admin1");
        }

        // admin1 bị khóa
        assertThrows(BusinessException.class, () -> rateLimiter.checkAllowed("admin1"));

        // admin2 vẫn bình thường
        assertDoesNotThrow(() -> rateLimiter.checkAllowed("admin2"));
    }

    @Test
    void customThreshold_shouldBlockOnlyAtConfiguredLimitWithCustomMessage() {
        for (int i = 0; i < 19; i++) {
            rateLimiter.recordFailedAttempt("LOGIN_USER_admin");
        }
        assertDoesNotThrow(() -> rateLimiter.checkAllowed("LOGIN_USER_admin", 20, "khóa"));

        rateLimiter.recordFailedAttempt("LOGIN_USER_admin");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                rateLimiter.checkAllowed("LOGIN_USER_admin", 20, "Tài khoản tạm khóa đăng nhập"));
        assertEquals("Tài khoản tạm khóa đăng nhập", ex.getMessage());
    }

    @Test
    void activeUnexpiredKeys_shouldBeStrictlyBoundedByMaxTrackedKeys() {
        SensitiveActionRateLimiter bounded = new SensitiveActionRateLimiter(clock, 50);
        for (int i = 0; i < 250; i++) {
            clock.advance(Duration.ofMillis(10));
            bounded.recordFailedAttempt("attacker_" + i);
            assertTrue(bounded.trackedKeyCount() <= 50, "Map size must never exceed MAX_TRACKED_KEYS");
        }
        assertEquals(50, bounded.trackedKeyCount());
    }
}
