package com.botshop.bot.dto;

import com.botshop.bot.model.BotMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class BotConfigSaveRequest {
    @NotNull(message = "Mode is required")
    private BotMode mode;

    private String webhookUrl;
    private String webhookSecretToken;
    private Boolean clearWebhookSecret;

    private Long adminChatId;
    private String contactTelegram;
    private String contactPhone;

    @NotBlank(message = "Admin password is required")
    private String adminPassword;
}
