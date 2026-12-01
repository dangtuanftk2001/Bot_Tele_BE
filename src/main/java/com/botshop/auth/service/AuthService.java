package com.botshop.auth.service;

import com.botshop.auth.dto.ForgotPasswordRequest;
import com.botshop.auth.dto.ResetPasswordRequest;
import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.SensitiveActionRateLimiter;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

@Slf4j
@Service
public class AuthService {

    static final int OTP_VALID_MINUTES = 10;
    static final int OTP_RESEND_COOLDOWN_SECONDS = 60;
    static final int MAX_OTP_SENDS_PER_WINDOW = 3;
    static final int MAX_WRONG_OTP_PER_CODE = 5;
    static final int MAX_WRONG_OTP_PER_WINDOW = 10;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TelegramMessageGateway telegramGateway;
    private final SensitiveActionRateLimiter rateLimiter;
    private final Clock clock;

    @Autowired(required = false)
    private RefreshSessionService refreshSessionService;

    // In-memory cache for OTPs
    // Key: username (lowercase), Value: OtpData
    private final Map<String, OtpData> otpCache = new ConcurrentHashMap<>();

    private static class OtpData {
        final String otp;
        final LocalDateTime expiryTime;
        final LocalDateTime sentAt;
        int failedAttempts;

        OtpData(String otp, LocalDateTime expiryTime, LocalDateTime sentAt) {
            this.otp = otp;
            this.expiryTime = expiryTime;
            this.sentAt = sentAt;
        }
    }

    @Autowired
    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder,
                       TelegramMessageGateway telegramGateway, SensitiveActionRateLimiter rateLimiter) {
        this(userRepository, passwordEncoder, telegramGateway, rateLimiter, Clock.systemDefaultZone());
    }

    AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder,
                TelegramMessageGateway telegramGateway, SensitiveActionRateLimiter rateLimiter, Clock clock) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.telegramGateway = telegramGateway;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private static String cacheKey(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    public void generateAndSendOtp(ForgotPasswordRequest request) {
        LocalDateTime now = now();
        // Cleanup expired OTPs (Simple GC)
        otpCache.entrySet().removeIf(entry -> entry.getValue().expiryTime.isBefore(now));

        String key = cacheKey(request.getUsername());

        // Giới hạn số lần phát OTP: nếu không, kẻ tấn công sai 5 lần rồi xin mã mới để reset bộ đếm
        String sendLimitKey = "OTP_SEND_" + key;
        rateLimiter.checkAllowed(sendLimitKey, MAX_OTP_SENDS_PER_WINDOW,
                "Bạn đã yêu cầu mã OTP quá nhiều lần. Vui lòng thử lại sau 10 phút.");

        OtpData existing = otpCache.get(key);
        if (existing != null && existing.sentAt.plusSeconds(OTP_RESEND_COOLDOWN_SECONDS).isAfter(now)) {
            throw new BusinessException("Vui lòng đợi " + OTP_RESEND_COOLDOWN_SECONDS + " giây trước khi yêu cầu mã OTP mới.");
        }
        rateLimiter.recordFailedAttempt(sendLimitKey);

        // Chống dò tên đăng nhập: user không tồn tại / chưa liên kết Telegram -> trả về im lặng như thành công
        User user = userRepository.findByUsername(request.getUsername()).orElse(null);
        if (user == null || user.getTelegramChatId() == null || user.getTelegramChatId().trim().isEmpty()) {
            log.warn("OTP_REQUEST_IGNORED username={} reason={}", key, user == null ? "USER_NOT_FOUND" : "TELEGRAM_NOT_LINKED");
            return;
        }

        String otp = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
        otpCache.put(key, new OtpData(otp, now.plusMinutes(OTP_VALID_MINUTES), now));

        // Send via Telegram Bot
        SendMessage message = new SendMessage();
        message.setChatId(user.getTelegramChatId());
        message.setText("🔐 *YÊU CẦU ĐẶT LẠI MẬT KHẨU*\n\n" +
                "Tài khoản: `" + user.getUsername() + "`\n" +
                "Mã OTP của bạn là: `" + otp + "`\n\n" +
                "_Mã này có hiệu lực trong " + OTP_VALID_MINUTES + " phút. Nếu không phải bạn yêu cầu, hãy bỏ qua tin nhắn này._");
        message.setParseMode("Markdown");

        TelegramSendResult sendResult = telegramGateway.sendMessage(message);
        if (!sendResult.isSuccess()) {
            otpCache.remove(key);
            if (sendResult.getErrorMessage() != null && sendResult.getErrorMessage().contains("chat not found")) {
                throw new BusinessException("Chưa thể gửi tin nhắn. Vui lòng vào Telegram, tìm bot của cửa hàng và nhấn /start trước khi lấy mã OTP.");
            }
            throw new BusinessException("Lỗi gửi tin nhắn Telegram: " + sendResult.getErrorMessage());
        }
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest request) {
        String key = cacheKey(request.getUsername());

        // Giới hạn tổng số lần nhập sai theo username, không phụ thuộc việc xin mã mới
        String verifyLimitKey = "OTP_VERIFY_" + key;
        rateLimiter.checkAllowed(verifyLimitKey, MAX_WRONG_OTP_PER_WINDOW,
                "Bạn đã nhập sai OTP quá nhiều lần. Vui lòng thử lại sau 10 phút.");

        LocalDateTime now = now();
        String[] failure = new String[1];
        boolean[] verified = new boolean[1];
        byte[] submitted = (request.getOtp() != null ? request.getOtp().trim() : "").getBytes(StandardCharsets.UTF_8);

        // compute() khóa theo key -> tăng failedAttempts atomic khi nhiều request đoán OTP song song.
        // OTP đúng bị xóa NGAY trong compute (trả null): request song song thứ hai cùng mã sẽ thấy data == null.
        otpCache.compute(key, (k, data) -> {
            if (data == null) {
                failure[0] = "Mã OTP không hợp lệ hoặc không tồn tại.";
                return null;
            }
            if (data.expiryTime.isBefore(now)) {
                failure[0] = "Mã OTP đã hết hạn.";
                return null;
            }
            if (!MessageDigest.isEqual(data.otp.getBytes(StandardCharsets.UTF_8), submitted)) {
                data.failedAttempts++;
                if (data.failedAttempts >= MAX_WRONG_OTP_PER_CODE) {
                    failure[0] = "Mã OTP đã bị hủy do nhập sai " + MAX_WRONG_OTP_PER_CODE + " lần. Vui lòng yêu cầu mã mới.";
                    return null;
                }
                failure[0] = "Mã OTP không chính xác. Bạn còn " + (MAX_WRONG_OTP_PER_CODE - data.failedAttempts) + " lần thử.";
                return data;
            }
            verified[0] = true;
            return null; // Dùng một lần
        });

        if (failure[0] != null || !verified[0]) {
            rateLimiter.recordFailedAttempt(verifyLimitKey);
            throw new BusinessException(failure[0]);
        }

        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new BusinessException("Mã OTP không hợp lệ hoặc không tồn tại."));

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        // Reset mật khẩu (thường do nghi lộ) phải thu hồi mọi phiên cũ & refresh family
        user.bumpTokenVersion();
        userRepository.save(user);
        if (refreshSessionService != null) {
            refreshSessionService.revokeAllForUser(user.getId());
        }

        rateLimiter.reset(verifyLimitKey);
    }
}
