package com.botshop.bot.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Yêu cầu cập nhật / gửi thử lời chào /start.
 * Không kèm adminPassword: đây là nội dung hiển thị, không phải bí mật bot.
 *
 * Các biến được hỗ trợ thay thế tự động từ thông tin Telegram của khách:
 * - {firstName} : Tên của khách hàng (VD: Mạnh)
 * - {lastName}  : Họ của khách hàng (VD: Phạm, tự động bỏ qua nếu không có)
 * - {fullName}  : Họ và tên ghép lại (VD: Phạm Mạnh)
 * - {username}  : Tên người dùng Telegram có @ (VD: @manh_demo, nếu chưa đặt sẽ tự thay bằng Họ tên)
 */
@Data
public class WelcomeMessageRequest {

    /** null hoặc rỗng = khôi phục template mặc định. */
    @Size(max = 4096, message = "Lời chào không được vượt quá 4096 ký tự")
    private String welcomeMessage;
}
