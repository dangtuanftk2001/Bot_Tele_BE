package com.botshop.user.dto;

import com.botshop.user.Role;
import lombok.Data;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Data
public class UserUpdateRequest {
    @NotBlank(message = "Họ và tên không được để trống")
    private String fullName;

    private String email;

    @NotNull(message = "Vai trò không được để trống")
    private Role role;

    @NotNull(message = "Trạng thái hoạt động không được để trống")
    private Boolean isActive;
    
    // Optional: Mật khẩu mới (nếu muốn đổi)
    private String newPassword;
    
    private String telegramChatId;
    
    private String phoneNumber;
    
    private String zalo;
    
    private String telegramUsername;
    
    private Boolean isSupportContact;

    // Mật khẩu xác nhận của Admin (bắt buộc khi nâng quyền ADMIN hoặc đổi mật khẩu người khác)
    private String adminPassword;
}
