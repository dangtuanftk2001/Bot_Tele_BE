package com.botshop.bot;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "telegram.bot")
@Getter
@Setter
public class BotConfig {
    private String username;
    private String token;
    private Long adminChatId;
    private String contactTelegram;
    private String contactPhone;
    private boolean webhookEnabled;
    private String webhookUrl;
}
