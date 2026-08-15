package com.botshop.bot;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

@Configuration
@ConfigurationProperties(prefix = "telegram.bot")
@Getter
@Setter
public class BotConfig {
    private String username;
    private String token;
    private Long adminChatId;
    private List<Long> adminUserIds = new ArrayList<>();
    private String contactTelegram;
    private String contactPhone;
    private boolean webhookEnabled;
    private String webhookUrl;
    private String webhookSecretToken;

    public boolean isAdminUser(Long telegramUserId) {
        if (telegramUserId == null) return false;
        if (adminChatId != null && adminChatId.equals(telegramUserId)) return true;
        return adminUserIds != null && adminUserIds.contains(telegramUserId);
    }
}
