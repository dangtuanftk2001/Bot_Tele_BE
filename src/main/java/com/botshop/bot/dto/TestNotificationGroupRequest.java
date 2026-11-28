package com.botshop.bot.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class TestNotificationGroupRequest {
    @NotNull(message = "Chat ID nhóm không được để trống")
    private Long chatId;
    private String groupName;
}
