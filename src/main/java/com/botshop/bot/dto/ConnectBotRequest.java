package com.botshop.bot.dto;

import com.botshop.bot.model.BotMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ConnectBotRequest {
    @NotBlank(message = "Bot token is required")
    private String botToken;

    @NotNull(message = "Mode is required")
    private BotMode mode = BotMode.LONG_POLLING;

    private String webhookUrl;

    @NotBlank(message = "Admin password is required")
    private String adminPassword;
}
