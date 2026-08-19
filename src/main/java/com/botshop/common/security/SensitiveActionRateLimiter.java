package com.botshop.common.security;

import com.botshop.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class SensitiveActionRateLimiter {

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final int LOCK_MINUTES = 10;

    private final Clock clock;

    private static class AttemptTracker {
        int failedCount;
        LocalDateTime lastFailedAt;

        AttemptTracker(int failedCount, LocalDateTime lastFailedAt) {
            this.failedCount = failedCount;
            this.lastFailedAt = lastFailedAt;
        }
    }

    private final Map<String, AttemptTracker> trackers = new ConcurrentHashMap<>();

    public SensitiveActionRateLimiter() {
        this(Clock.systemUTC());
    }

    SensitiveActionRateLimiter(Clock clock) {
        this.clock = clock;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private boolean isExpired(LocalDateTime lastFailedAt, LocalDateTime currentTime) {
        LocalDateTime expiresAt = lastFailedAt.plusMinutes(LOCK_MINUTES);
        return !expiresAt.isAfter(currentTime);
    }

    public void checkAllowed(String username) {
        cleanupExpired();
        String key = username != null ? username : "anon";
        AttemptTracker tracker = trackers.get(key);
        if (tracker != null && tracker.failedCount >= MAX_FAILED_ATTEMPTS) {
            throw new BusinessException("Bạn đã nhập sai mật khẩu quá 5 lần liên tiếp. Thao tác nhạy cảm tạm khóa trong 10 phút để bảo vệ tài khoản.");
        }
    }

    public void recordFailedAttempt(String username) {
        String key = username != null ? username : "anon";
        LocalDateTime currentTime = now();
        trackers.compute(key, (k, v) -> {
            if (v == null || isExpired(v.lastFailedAt, currentTime)) {
                return new AttemptTracker(1, currentTime);
            }
            v.failedCount++;
            v.lastFailedAt = currentTime;
            return v;
        });
    }

    public void reset(String username) {
        if (username != null) {
            trackers.remove(username);
        }
    }

    private void cleanupExpired() {
        LocalDateTime currentTime = now();
        trackers.entrySet().removeIf(entry -> isExpired(entry.getValue().lastFailedAt, currentTime));
    }
}
