package com.botshop.auth.service;

import com.botshop.auth.dto.ForgotPasswordRequest;
import com.botshop.auth.dto.ResetPasswordRequest;
import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TelegramMessageGateway telegramGateway;
    
    // In-memory cache for OTPs
    // Key: username, Value: OtpData
    private final Map<String, OtpData> otpCache = new ConcurrentHashMap<>();

    private static class OtpData {
        String otp;
        LocalDateTime expiryTime;

        OtpData(String otp, LocalDateTime expiryTime) {
            this.otp = otp;
            this.expiryTime = expiryTime;
        }
    }

    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder, TelegramMessageGateway telegramGateway) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.telegramGateway = telegramGateway;
    }

    public void generateAndSendOtp(ForgotPasswordRequest request) {
        // Cleanup expired OTPs (Simple GC)
        otpCache.entrySet().removeIf(entry -> entry.getValue().expiryTime.isBefore(LocalDateTime.now()));

        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new RuntimeException("Tên đăng nhập không tồn tại."));

        if (user.getTelegramChatId() == null || user.getTelegramChatId().trim().isEmpty()) {
            throw new RuntimeException("Tài khoản này chưa liên kết ID Telegram. Vui lòng liên hệ Admin khác để đặt lại mật khẩu.");
        }

        // Generate 6 digit OTP
        String otp = String.format("%06d", new Random().nextInt(999999));
        
        // Save to cache (valid for 10 minutes)
        otpCache.put(user.getUsername(), new OtpData(otp, LocalDateTime.now().plusMinutes(10)));

        // Send via Telegram Bot
        SendMessage message = new SendMessage();
        message.setChatId(user.getTelegramChatId());
        message.setText("🔐 *YÊU CẦU ĐẶT LẠI MẬT KHẨU*\n\n" +
                "Tài khoản: `" + user.getUsername() + "`\n" +
                "Mã OTP của bạn là: `" + otp + "`\n\n" +
                "_Mã này có hiệu lực trong 10 phút. Nếu không phải bạn yêu cầu, hãy bỏ qua tin nhắn này._");
        message.setParseMode("Markdown");

        TelegramSendResult sendResult = telegramGateway.sendMessage(message);
        if (!sendResult.isSuccess()) {
            if (sendResult.getErrorMessage() != null && sendResult.getErrorMessage().contains("chat not found")) {
                throw new RuntimeException("Chưa thể gửi tin nhắn. Vui lòng vào Telegram, tìm bot của cửa hàng và nhấn /start trước khi lấy mã OTP.");
            }
            throw new RuntimeException("Lỗi gửi tin nhắn Telegram: " + sendResult.getErrorMessage());
        }
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest request) {
        OtpData otpData = otpCache.get(request.getUsername());

        if (otpData == null) {
            throw new RuntimeException("Mã OTP không hợp lệ hoặc không tồn tại.");
        }

        if (otpData.expiryTime.isBefore(LocalDateTime.now())) {
            otpCache.remove(request.getUsername());
            throw new RuntimeException("Mã OTP đã hết hạn.");
        }

        if (!otpData.otp.equals(request.getOtp())) {
            throw new RuntimeException("Mã OTP không chính xác.");
        }

        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new RuntimeException("Tên đăng nhập không tồn tại."));

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);

        // Clear OTP after successful reset
        otpCache.remove(request.getUsername());
    }
}
