package com.botshop.user.dto;

import com.botshop.user.Role;
import lombok.Builder;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Builder
public class UserDTO {
    private Long id;
    private String username;
    private String fullName;
    private String email;
    private Role role;
    private Boolean isActive;
    private Boolean isDeleted;
    private LocalDateTime deletedAt;
    private String telegramChatId;
    private String phoneNumber;
    private String zalo;
    private String telegramUsername;
    private Boolean isSupportContact;
    private LocalDateTime createdAt;
}
