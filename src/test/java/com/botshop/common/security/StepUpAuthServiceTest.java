package com.botshop.common.security;

import com.botshop.common.exception.BusinessException;
import com.botshop.user.AdminAuditLogRepository;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StepUpAuthServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private AdminAuditLogRepository adminAuditLogRepository;
    @Spy private SensitiveActionRateLimiter rateLimiter = new SensitiveActionRateLimiter();

    @InjectMocks
    private StepUpAuthService service;

    private User user(Role role) {
        User u = new User();
        u.setId(2L);
        u.setUsername("actor");
        u.setPassword("hashed");
        u.setRole(role);
        u.setIsActive(true);
        u.setIsDeleted(false);
        return u;
    }

    @BeforeEach
    void setUp() {
        rateLimiter.reset("actor");
    }

    @Test
    @DisplayName("ADMIN đúng mật khẩu: trả về User")
    void admin_withCorrectPassword_shouldPass() {
        when(userRepository.findByUsername("actor")).thenReturn(Optional.of(user(Role.ADMIN)));
        when(passwordEncoder.matches("secret", "hashed")).thenReturn(true);

        User verified = service.verifyAdmin("actor", "secret", "TEST");

        assertEquals("actor", verified.getUsername());
    }

    @Test
    @DisplayName("STAFF đúng mật khẩu vẫn bị từ chối")
    void staff_withCorrectPassword_shouldBeRejected() {
        when(userRepository.findByUsername("actor")).thenReturn(Optional.of(user(Role.STAFF)));
        lenient().when(passwordEncoder.matches("secret", "hashed")).thenReturn(true);

        assertThrows(BusinessException.class, () -> service.verifyAdmin("actor", "secret", "TEST"));
    }

    @Test
    @DisplayName("Thiếu mật khẩu: từ chối, không tra DB")
    void blankPassword_shouldBeRejected() {
        assertThrows(BusinessException.class, () -> service.verifyAdmin("actor", "  ", "TEST"));
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("Sai 5 lần: lần 6 bị khóa ngay cả khi nhập đúng mật khẩu")
    void fiveWrongAttempts_shouldLockEvenCorrectPassword() {
        when(userRepository.findByUsername("actor")).thenReturn(Optional.of(user(Role.ADMIN)));
        when(passwordEncoder.matches("wrong", "hashed")).thenReturn(false);

        for (int i = 0; i < 5; i++) {
            assertThrows(BusinessException.class, () -> service.verifyAdmin("actor", "wrong", "TEST"));
        }

        BusinessException locked = assertThrows(BusinessException.class, () -> service.verifyAdmin("actor", "secret", "TEST"));
        assertTrue(locked.getMessage().contains("10 phút"));
        verify(passwordEncoder, never()).matches(eq("secret"), anyString());
    }
}
