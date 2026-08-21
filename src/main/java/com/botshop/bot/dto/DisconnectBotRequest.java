package com.botshop.bot.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class DisconnectBotRequest {
    @NotBlank(message = "Admin password is required")
    private String adminPassword;
}
