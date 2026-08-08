package com.botshop.bot;

import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.TelegramBotsApi;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.updatesreceivers.DefaultBotSession;

@Component
public class BotInitializer {

    private final BotShopTelegramBot bot;
    private final BotConfig botConfig;

    public BotInitializer(BotShopTelegramBot bot, BotConfig botConfig) {
        this.bot = bot;
        this.botConfig = botConfig;
    }

    @EventListener({ContextRefreshedEvent.class})
    public void init() {
        try {
            if (!botConfig.isWebhookEnabled()) {
                TelegramBotsApi telegramBotsApi = new TelegramBotsApi(DefaultBotSession.class);
                telegramBotsApi.registerBot(bot);
                System.out.println("====== ĐÃ KẾT NỐI TELEGRAM BOT (LONG POLLING) THÀNH CÔNG ======");
            } else {
                System.out.println("====== TELEGRAM BOT ĐANG CHẠY CHẾ ĐỘ WEBHOOK ======");
            }
        } catch (TelegramApiException e) {
            System.err.println("Lỗi khi đăng ký bot: " + e.getMessage());
        }
    }
}
