package com.botshop.common.security;

import com.botshop.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class SensitiveActionRateLimiter {

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final int LOCK_MINUTES = 10;
    public static final int DEFAULT_MAX_TRACKED_KEYS = 10_000;

    private final Clock clock;
    private final int maxTrackedKeys;
    private final Object evictionLock = new Object();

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
        this(Clock.systemUTC(), DEFAULT_MAX_TRACKED_KEYS);
    }

    SensitiveActionRateLimiter(Clock clock) {
        this(clock, DEFAULT_MAX_TRACKED_KEYS);
    }

    SensitiveActionRateLimiter(Clock clock, int maxTrackedKeys) {
        this.clock = clock;
        this.maxTrackedKeys = Math.max(1, maxTrackedKeys);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private boolean isExpired(LocalDateTime lastFailedAt, LocalDateTime currentTime) {
        LocalDateTime expiresAt = lastFailedAt.plusMinutes(LOCK_MINUTES);
        return !expiresAt.isAfter(currentTime);
    }

    public void checkAllowed(String username) {
        checkAllowed(username, MAX_FAILED_ATTEMPTS,
                "Bạn đã nhập sai mật khẩu quá 5 lần liên tiếp. Thao tác nhạy cảm tạm khóa trong 10 phút để bảo vệ tài khoản.");
    }

    /** Chặn khi key đã đạt maxAttempts lần ghi nhận trong cửa sổ 10 phút gần nhất. */
    public void checkAllowed(String key, int maxAttempts, String message) {
        cleanupExpired();
        AttemptTracker tracker = trackers.get(key != null ? key : "anon");
        if (tracker != null && tracker.failedCount >= maxAttempts) {
            throw new BusinessException(message);
        }
    }

    public void recordFailedAttempt(String username) {
        String key = username != null ? username : "anon";
        LocalDateTime currentTime = now();

        if (!trackers.containsKey(key) && trackers.size() >= maxTrackedKeys) {
            evictToCapacity();
        }

        trackers.compute(key, (k, v) -> {
            if (v == null || isExpired(v.lastFailedAt, currentTime)) {
                return new AttemptTracker(1, currentTime);
            }
            v.failedCount++;
            v.lastFailedAt = currentTime;
            return v;
        });

        // Phòng trường hợp nhiều thread chèn đồng thời vượt quá maxTrackedKeys
        if (trackers.size() > maxTrackedKeys) {
            evictToCapacity();
        }
    }

    public void reset(String username) {
        if (username != null) {
            trackers.remove(username);
        }
    }

    public int trackedKeyCount() {
        return trackers.size();
    }

    private void evictToCapacity() {
        synchronized (evictionLock) {
            cleanupExpired();
            if (trackers.size() < maxTrackedKeys) {
                return;
            }
            int toRemove = (trackers.size() - maxTrackedKeys) + 1;
            List<String> oldestKeys = trackers.entrySet().stream()
                    .sorted(Comparator.comparing(e -> e.getValue().lastFailedAt))
                    .limit(toRemove)
                    .map(Map.Entry::getKey)
                    .toList();
            for (String k : oldestKeys) {
                trackers.remove(k);
            }
        }
    }

    private void cleanupExpired() {
        LocalDateTime currentTime = now();
        trackers.entrySet().removeIf(entry -> isExpired(entry.getValue().lastFailedAt, currentTime));
    }
}
