package com.botshop.user.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DeleteUserRequest {

    @NotBlank(message = "Mật khẩu xác nhận của Super Admin không được để trống")
    private String adminPassword;
}
