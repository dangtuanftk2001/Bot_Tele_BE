package com.botshop.user.service;

import com.botshop.account.repository.AccountImportLogRepository;
import com.botshop.bot.repository.BotConfigAuditLogRepository;
import com.botshop.common.security.SensitiveActionRateLimiter;
import com.botshop.notification.repository.UserNotificationReadRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import com.botshop.user.dto.UserUpdateRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServiceAccountTakeoverTest {

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private SensitiveActionRateLimiter rateLimiter;
    @Mock private OrderRepository orderRepository;
    @Mock private PaymentWebhookEventRepository paymentWebhookEventRepository;
    @Mock private BotConfigAuditLogRepository botConfigAuditLogRepository;
    @Mock private AccountImportLogRepository accountImportLogRepository;
    @Mock private UserNotificationReadRepository userNotificationReadRepository;

    @InjectMocks
    private UserService userService;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void loginAs(long userId) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "HS512").claim("user", Map.of("id", userId)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    private User user(long id, Role role, String chatId) {
        return User.builder().id(id).username("user" + id).password("hash" + id).role(role)
                .isActive(true).isDeleted(false).telegramChatId(chatId).build();
    }

    private UserUpdateRequest request(Role role, String chatId, String adminPassword) {
        UserUpdateRequest request = new UserUpdateRequest();
        request.setFullName("Tên");
        request.setRole(role);
        request.setIsActive(true);
        request.setTelegramChatId(chatId);
        request.setAdminPassword(adminPassword);
        return request;
    }

    @Test
    @DisplayName("Token ADMIN bị đánh cắp: tự đổi Chat ID nhận OTP qua /users/{ownId} bị chặn")
    void updateSelf_changeOtpChatId_shouldBeRejected() {
        loginAs(2L);
        User admin = user(2L, Role.ADMIN, "111");
        when(userRepository.findById(2L)).thenReturn(Optional.of(admin));

        RuntimeException ex = assertThrows(RuntimeException.class, () ->
                userService.updateUser(2L, request(Role.ADMIN, "999", null)));

        assertTrue(ex.getMessage().contains("Hồ sơ cá nhân"));
        assertEquals("111", admin.getTelegramChatId());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("ADMIN thường đổi Chat ID của nhân viên khác: bị chặn, kể cả có mật khẩu")
    void adminChangesOthersChatId_shouldBeRejected() {
        loginAs(2L);
        User staff = user(3L, Role.STAFF, "333");
        when(userRepository.findById(3L)).thenReturn(Optional.of(staff));

        assertThrows(RuntimeException.class, () ->
                userService.updateUser(3L, request(Role.STAFF, "999", "matkhau")));

        assertEquals("333", staff.getTelegramChatId());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("ADMIN thường nâng STAFF lên ADMIN bằng mật khẩu của chính mình: bị chặn")
    void nonSuperAdminPromotesToAdmin_shouldBeRejected() {
        loginAs(2L);
        User staff = user(3L, Role.STAFF, null);
        when(userRepository.findById(3L)).thenReturn(Optional.of(staff));

        RuntimeException ex = assertThrows(RuntimeException.class, () ->
                userService.updateUser(3L, request(Role.ADMIN, null, "matkhau")));

        assertTrue(ex.getMessage().contains("SUPER ADMIN"));
        assertEquals(Role.STAFF, staff.getRole());
        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    @DisplayName("Super Admin đổi Chat ID nhân viên (có mật khẩu): cho phép và thu hồi token của nhân viên")
    void superAdminChangesOthersChatId_shouldSucceedAndRevokeTokens() {
        loginAs(1L);
        User superAdmin = user(1L, Role.ADMIN, "100");
        User staff = user(3L, Role.STAFF, "333");
        when(userRepository.findById(3L)).thenReturn(Optional.of(staff));
        when(userRepository.findById(1L)).thenReturn(Optional.of(superAdmin));
        when(passwordEncoder.matches("matkhau", "hash1")).thenReturn(true);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        userService.updateUser(3L, request(Role.STAFF, "999", "matkhau"));

        assertEquals("999", staff.getTelegramChatId());
        assertEquals(1, staff.getTokenVersion());
    }

    @Test
    @DisplayName("Sửa thông tin thường, không đụng Chat ID (FE không gửi): không bắt mật khẩu")
    void updateWithoutChatIdChange_shouldNotRequirePassword() {
        loginAs(2L);
        User staff = user(3L, Role.STAFF, "333");
        when(userRepository.findById(3L)).thenReturn(Optional.of(staff));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        assertDoesNotThrow(() -> userService.updateUser(3L, request(Role.STAFF, null, null)));
        assertEquals("333", staff.getTelegramChatId());
    }
}
