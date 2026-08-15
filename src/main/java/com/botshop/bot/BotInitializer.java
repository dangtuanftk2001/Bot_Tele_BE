package com.botshop.bot;

import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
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
    @Async
    public void init() {
        try {
            if (!botConfig.isWebhookEnabled()) {
                TelegramBotsApi telegramBotsApi = new TelegramBotsApi(DefaultBotSession.class);
                telegramBotsApi.registerBot(bot);
                System.out.println("====== ĐÃ KẾT NỐI TELEGRAM BOT (LONG POLLING) THÀNH CÔNG ======");
            } else {
                System.out.println("====== TELEGRAM BOT ĐANG CHẠY CHẾ ĐỘ WEBHOOK ======");
                if (botConfig.getWebhookUrl() != null && !botConfig.getWebhookUrl().isEmpty()) {
                    String setWebhookUrl = "https://api.telegram.org/bot" + botConfig.getToken() + "/setWebhook?url=" + botConfig.getWebhookUrl();
                    if (botConfig.getWebhookSecretToken() != null && !botConfig.getWebhookSecretToken().trim().isEmpty()) {
                        setWebhookUrl += "&secret_token=" + botConfig.getWebhookSecretToken().trim();
                    }
                    RestTemplate restTemplate = new RestTemplate();
                    ResponseEntity<String> response = restTemplate.getForEntity(setWebhookUrl, String.class);
                    System.out.println("====== ĐÃ TỰ ĐỘNG ĐĂNG KÝ WEBHOOK THÀNH CÔNG: " + response.getBody() + " ======");
                } else {
                    System.err.println("CẢNH BÁO: Đã bật Webhook nhưng chưa cấu hình webhook-url trong file yml/biến môi trường!");
                }
            }
        } catch (TelegramApiException e) {
            System.err.println("Lỗi khi đăng ký bot: " + e.getMessage());
        } catch (Exception e) {
            System.err.println("Lỗi khi gọi API đăng ký webhook: " + e.getMessage());
        }
    }
}
