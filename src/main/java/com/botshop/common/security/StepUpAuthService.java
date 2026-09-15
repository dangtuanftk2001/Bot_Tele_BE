package com.botshop.common.security;

import com.botshop.common.exception.BusinessException;
import com.botshop.user.AdminAuditLog;
import com.botshop.user.AdminAuditLogRepository;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class StepUpAuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SensitiveActionRateLimiter rateLimiter;
    private final AdminAuditLogRepository adminAuditLogRepository;

    /** Bắt nhập lại mật khẩu ADMIN cho thao tác dính tiền. Sai 5 lần -> khóa 10 phút (dùng chung limiter). */
    public User verifyAdmin(String username, String adminPassword, String action) {
        rateLimiter.checkAllowed(username);
        if (adminPassword == null || adminPassword.isBlank()) {
            throw new BusinessException("Vui lòng nhập mật khẩu Admin để xác nhận thao tác này");
        }
        User user = userRepository.findByUsername(username).orElse(null);
        boolean valid = user != null
                && Boolean.TRUE.equals(user.getIsActive())
                && !Boolean.TRUE.equals(user.getIsDeleted())
                && user.getRole() == Role.ADMIN
                && passwordEncoder.matches(adminPassword, user.getPassword());
        if (!valid) {
            rateLimiter.recordFailedAttempt(username);
            log.warn("STEP_UP_FAILED actor={} action={}", username, action);
            throw new BusinessException("Mật khẩu xác nhận không chính xác");
        }
        rateLimiter.reset(username);
        return user;
    }

    /** Gọi bên trong @Transactional của nghiệp vụ để audit rollback cùng thao tác. */
    public void audit(String username, String action, String targetId, String details) {
        adminAuditLogRepository.save(AdminAuditLog.builder()
                .adminUsername(username != null ? username : "ADMIN")
                .actionType(action)
                .targetId(targetId)
                .details(details)
                .build());
    }
}
