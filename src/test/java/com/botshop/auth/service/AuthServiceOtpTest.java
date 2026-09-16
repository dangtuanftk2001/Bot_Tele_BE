package com.botshop.auth.service;

import com.botshop.auth.dto.ForgotPasswordRequest;
import com.botshop.auth.dto.ResetPasswordRequest;
import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.SensitiveActionRateLimiter;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceOtpTest {

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private TelegramMessageGateway telegramGateway;

    private MutableClock clock;
    private AuthService authService;
    private User admin;

    private static class MutableClock extends Clock {
        private Instant instant = Instant.parse("2026-09-13T08:00:00Z");
        void advance(Duration d) { instant = instant.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }

    @BeforeEach
    void setUp() {
        clock = new MutableClock();
        authService = new AuthService(userRepository, passwordEncoder, telegramGateway, new SensitiveActionRateLimiter(), clock);
        admin = new User();
        admin.setUsername("admin");
        admin.setTelegramChatId("123456");
    }

    private ForgotPasswordRequest forgot(String username) {
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setUsername(username);
        return request;
    }

    private ResetPasswordRequest reset(String otp) {
        ResetPasswordRequest request = new ResetPasswordRequest();
        request.setUsername("admin");
        request.setOtp(otp);
        request.setNewPassword("NewPass@123");
        return request;
    }

    private String requestOtpAndCapture() {
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(admin));
        when(telegramGateway.sendMessage(any(SendMessage.class))).thenReturn(TelegramSendResult.ok(null));
        authService.generateAndSendOtp(forgot("admin"));
        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramGateway, atLeastOnce()).sendMessage(captor.capture());
        Matcher m = Pattern.compile("Mã OTP của bạn là: `(\\d{6})`").matcher(captor.getValue().getText());
        assertTrue(m.find());
        return m.group(1);
    }

    private String wrongOtp(String otp) {
        return otp.equals("000000") ? "111111" : "000000";
    }

    @Test
    @DisplayName("Username không tồn tại: trả về im lặng, không lộ thông tin, không gửi Telegram")
    void unknownUser_shouldReturnSilently() {
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> authService.generateAndSendOtp(forgot("ghost")));
        verify(telegramGateway, never()).sendMessage(any());
    }

    @Test
    @DisplayName("Sai OTP 5 lần: mã bị hủy, nhập đúng sau đó cũng không đổi được mật khẩu")
    void fiveWrongAttempts_shouldInvalidateOtp() {
        String otp = requestOtpAndCapture();

        for (int i = 1; i <= 4; i++) {
            BusinessException ex = assertThrows(BusinessException.class, () -> authService.resetPassword(reset(wrongOtp(otp))));
            assertTrue(ex.getMessage().contains("không chính xác"));
        }
        BusinessException fifth = assertThrows(BusinessException.class, () -> authService.resetPassword(reset(wrongOtp(otp))));
        assertTrue(fifth.getMessage().contains("đã bị hủy"));

        BusinessException afterCancel = assertThrows(BusinessException.class, () -> authService.resetPassword(reset(otp)));
        assertTrue(afterCancel.getMessage().contains("không hợp lệ"));
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Xin mã mới không reset được giới hạn sai tổng: sai 10 lần trong cửa sổ -> khóa")
    void requestingNewOtp_shouldNotResetGlobalWrongLimit() {
        String otp1 = requestOtpAndCapture();
        for (int i = 0; i < 5; i++) {
            assertThrows(BusinessException.class, () -> authService.resetPassword(reset(wrongOtp(otp1))));
        }

        clock.advance(Duration.ofSeconds(61));
        String otp2 = requestOtpAndCapture();
        for (int i = 0; i < 5; i++) {
            assertThrows(BusinessException.class, () -> authService.resetPassword(reset(wrongOtp(otp2))));
        }

        BusinessException locked = assertThrows(BusinessException.class, () -> authService.resetPassword(reset(otp2)));
        assertTrue(locked.getMessage().contains("quá nhiều lần"));
    }

    @Test
    @DisplayName("Xin OTP lại trong vòng 60 giây: bị chặn cooldown")
    void resendWithinCooldown_shouldBeRejected() {
        requestOtpAndCapture();

        BusinessException ex = assertThrows(BusinessException.class, () -> authService.generateAndSendOtp(forgot("admin")));
        assertTrue(ex.getMessage().contains("60 giây"));
    }

    @Test
    @DisplayName("Xin OTP lần thứ 4 trong cửa sổ 10 phút: bị chặn")
    void fourthOtpRequest_shouldBeRateLimited() {
        requestOtpAndCapture();
        clock.advance(Duration.ofSeconds(61));
        authService.generateAndSendOtp(forgot("admin"));
        clock.advance(Duration.ofSeconds(61));
        authService.generateAndSendOtp(forgot("admin"));
        clock.advance(Duration.ofSeconds(61));

        BusinessException ex = assertThrows(BusinessException.class, () -> authService.generateAndSendOtp(forgot("admin")));
        assertTrue(ex.getMessage().contains("quá nhiều lần"));
    }

    @Test
    @DisplayName("OTP đúng: đổi mật khẩu và xóa mã")
    void correctOtp_shouldResetPassword() {
        String otp = requestOtpAndCapture();
        when(passwordEncoder.encode("NewPass@123")).thenReturn("hashed");

        authService.resetPassword(reset(otp));

        assertEquals("hashed", admin.getPassword());
        verify(userRepository).save(admin);
        assertThrows(BusinessException.class, () -> authService.resetPassword(reset(otp)));
    }

    @Test
    @DisplayName("Nhiều request đồng thời cùng một OTP đúng: chỉ đúng 1 request đổi được mật khẩu")
    void concurrentResetsWithSameOtp_shouldSucceedExactlyOnce() throws Exception {
        String otp = requestOtpAndCapture();
        when(passwordEncoder.encode("NewPass@123")).thenReturn("hashed");

        int threads = 8;
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger successes = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        authService.resetPassword(reset(otp));
                        successes.incrementAndGet();
                    } catch (BusinessException ignored) {
                        // Mã đã bị request khác dùng
                    }
                    return null;
                }));
            }
            start.countDown();
            for (java.util.concurrent.Future<?> f : futures) {
                f.get(5, java.util.concurrent.TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, successes.get());
        verify(userRepository, times(1)).save(admin);
    }
}
