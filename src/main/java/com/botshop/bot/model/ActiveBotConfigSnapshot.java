package com.botshop.bot.model;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class ActiveBotConfigSnapshot {
    private final String botUsername;
    private final BotMode mode;
    private final String webhookSecretPlain;
    private final Long adminChatId;
    private final String contactTelegram;
    private final String contactPhone;
    private final String welcomeMessage;
}
