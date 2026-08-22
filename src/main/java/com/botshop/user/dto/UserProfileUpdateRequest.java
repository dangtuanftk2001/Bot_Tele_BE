package com.botshop.user.dto;

import lombok.Data;
import jakarta.validation.constraints.NotBlank;

@Data
public class UserProfileUpdateRequest {
    @NotBlank(message = "Họ và tên không được để trống")
    private String fullName;

    private String email;

    private String telegramChatId;
    
    private String phoneNumber;

    private String zalo;

    private String telegramUsername;

    private Boolean isSupportContact;
    
    private String newPassword;
    
    private String currentPassword;
}
