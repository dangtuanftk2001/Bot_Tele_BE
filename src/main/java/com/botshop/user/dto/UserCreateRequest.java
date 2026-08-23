package com.botshop.user.dto;

import com.botshop.user.Role;
import lombok.Data;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Data
public class UserCreateRequest {
    @NotBlank(message = "Tên đăng nhập không được để trống")
    private String username;

    @NotBlank(message = "Mật khẩu không được để trống")
    private String password;

    @NotBlank(message = "Họ và tên không được để trống")
    private String fullName;

    private String email;

    @NotNull(message = "Vai trò không được để trống")
    private Role role;

    private String phoneNumber;

    private String zalo;

    private String telegramUsername;

    private Boolean isSupportContact;

    // Mật khẩu xác nhận của Super Admin (bắt buộc khi tạo tài khoản ADMIN)
    private String adminPassword;
}
