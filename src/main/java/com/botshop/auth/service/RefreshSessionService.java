package com.botshop.auth.service;

import com.botshop.auth.entity.RefreshSession;
import com.botshop.auth.repository.RefreshSessionRepository;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.UUID;

/**
 * Quản lý phiên Refresh Token xoay vòng (Rotation) và thu hồi toàn bộ chuỗi (Family Revocation) khi phát hiện tái sử dụng.
 * - Token gốc chỉ cấp qua HttpOnly cookie (`botshop_refresh_token`), DB chỉ lưu mã băm SHA-256.
 */
@Slf4j
@Service
public class RefreshSessionService {

    public static class InvalidRefreshSessionException extends RuntimeException {
        private final boolean compromised;

        public InvalidRefreshSessionException(String message, boolean compromised) {
            super(message);
            this.compromised = compromised;
        }

        public boolean isCompromised() {
            return compromised;
        }
    }

    public record RotationResult(User user, String newRefreshToken) {}

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final RefreshSessionRepository sessionRepository;
    private final UserRepository userRepository;
    private final TransactionTemplate transactionTemplate;
    private final long refreshExpirationMs;

    @Autowired
    public RefreshSessionService(
            RefreshSessionRepository sessionRepository,
            UserRepository userRepository,
            PlatformTransactionManager transactionManager,
            @Value("${app.jwt.refreshExpirationMs:604800000}") long refreshExpirationMs
    ) {
        this.sessionRepository = sessionRepository;
        this.userRepository = userRepository;
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
        this.refreshExpirationMs = refreshExpirationMs;
    }

    public String issueNewSession(User user) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(status -> doIssueNewSession(user));
        }
        return doIssueNewSession(user);
    }

    private String doIssueNewSession(User user) {
        String rawToken = generateOpaqueToken();
        String familyId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();

        RefreshSession session = RefreshSession.builder()
                .userId(user.getId())
                .familyId(familyId)
                .tokenHash(sha256Hex(rawToken))
                .expiresAt(now.plusSeconds(Math.max(60L, refreshExpirationMs / 1000L)))
                .createdAt(now)
                .build();
        sessionRepository.saveAndFlush(session);
        return rawToken;
    }

    public RotationResult rotateSession(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new InvalidRefreshSessionException("Missing refresh token", false);
        }
        RotationOutcome outcome = transactionTemplate != null
                ? transactionTemplate.execute(status -> doRotateSession(rawRefreshToken.trim()))
                : doRotateSession(rawRefreshToken.trim());

        if (outcome == null || outcome.errorMessage() != null) {
            throw new InvalidRefreshSessionException(
                    outcome != null ? outcome.errorMessage() : "Refresh token invalid",
                    outcome != null && outcome.compromised()
            );
        }
        return new RotationResult(outcome.user(), outcome.newRawToken());
    }

    private record RotationOutcome(User user, String newRawToken, String errorMessage, boolean compromised) {}

    private RotationOutcome doRotateSession(String rawRefreshToken) {
        String hash = sha256Hex(rawRefreshToken);
        RefreshSession session = sessionRepository.findByTokenHashForUpdate(hash).orElse(null);
        if (session == null) {
            return new RotationOutcome(null, null, "Refresh token không tồn tại hoặc đã bị thu hồi", false);
        }

        LocalDateTime now = LocalDateTime.now();
        // PHÁT HIỆN TÁI SỬ DỤNG (Replay attack): token đã bị xoay vòng/thu hồi trước đó -> thu hồi TOÀN BỘ family!
        if (session.getRevokedAt() != null) {
            sessionRepository.revokeFamily(session.getFamilyId(), now);
            log.warn("SECURITY_ALERT: Phát hiện tái sử dụng Refresh Token (userId={}, familyId={}). Đã thu hồi toàn bộ chuỗi phiên!",
                    session.getUserId(), session.getFamilyId());
            return new RotationOutcome(null, null, "Phát hiện tái sử dụng phiên đăng nhập. Vui lòng đăng nhập lại.", true);
        }

        if (session.getExpiresAt().isBefore(now)) {
            session.setRevokedAt(now);
            sessionRepository.save(session);
            return new RotationOutcome(null, null, "Refresh token đã hết hạn", false);
        }

        User user = userRepository.findById(session.getUserId()).orElse(null);
        if (user == null || !Boolean.TRUE.equals(user.getIsActive()) || Boolean.TRUE.equals(user.getIsDeleted())) {
            sessionRepository.revokeAllForUser(session.getUserId(), now);
            return new RotationOutcome(null, null, "Tài khoản đã bị khóa hoặc vô hiệu hóa", false);
        }

        String nextRaw = generateOpaqueToken();
        String nextHash = sha256Hex(nextRaw);

        session.setRevokedAt(now);
        session.setReplacedByHash(nextHash);
        sessionRepository.save(session);

        RefreshSession rotated = RefreshSession.builder()
                .userId(user.getId())
                .familyId(session.getFamilyId())
                .tokenHash(nextHash)
                .expiresAt(now.plusSeconds(Math.max(60L, refreshExpirationMs / 1000L)))
                .createdAt(now)
                .build();
        sessionRepository.saveAndFlush(rotated);

        return new RotationOutcome(user, nextRaw, null, false);
    }

    public void revokeByRawToken(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        Runnable task = () -> sessionRepository.findByTokenHashForUpdate(sha256Hex(rawRefreshToken.trim()))
                .ifPresent(session -> sessionRepository.revokeFamily(session.getFamilyId(), LocalDateTime.now()));
        if (transactionTemplate != null) {
            transactionTemplate.executeWithoutResult(status -> task.run());
        } else {
            task.run();
        }
    }

    public int revokeAllForUser(Long userId) {
        if (userId == null) {
            return 0;
        }
        if (transactionTemplate != null) {
            Integer res = transactionTemplate.execute(s -> sessionRepository.revokeAllForUser(userId, LocalDateTime.now()));
            return res != null ? res : 0;
        }
        return sessionRepository.revokeAllForUser(userId, LocalDateTime.now());
    }

    static String generateOpaqueToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String sha256Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
