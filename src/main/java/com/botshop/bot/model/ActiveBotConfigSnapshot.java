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
    private final String categoryMenuMessage;
    private final String categoryProductsMessage;

    public ActiveBotConfigSnapshot(
            String botUsername,
            BotMode mode,
            String webhookSecretPlain,
            Long adminChatId,
            String contactTelegram,
            String contactPhone,
            String welcomeMessage) {
        this(botUsername, mode, webhookSecretPlain, adminChatId, contactTelegram, contactPhone,
                welcomeMessage, null, null);
    }
}
