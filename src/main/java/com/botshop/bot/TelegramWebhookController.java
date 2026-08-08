package com.botshop.bot;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.telegram.telegrambots.meta.api.objects.Update;

@RestController
@RequestMapping("/api/webhook/telegram")
public class TelegramWebhookController {

    private final BotShopTelegramBot bot;
    private final BotConfig botConfig;

    public TelegramWebhookController(BotShopTelegramBot bot, BotConfig botConfig) {
        this.bot = bot;
        this.botConfig = botConfig;
    }

    @PostMapping
    public ResponseEntity<String> onUpdateReceived(@RequestBody Update update) {
        if (!botConfig.isWebhookEnabled()) {
            return ResponseEntity.badRequest().body("Webhook is currently disabled in configuration");
        }
        
        try {
            // Chuyển tiếp gói tin update sang hàm xử lý chính của Bot
            bot.onUpdateReceived(update);
            return ResponseEntity.ok("OK");
        } catch (Exception e) {
            System.err.println("Lỗi xử lý webhook Telegram: " + e.getMessage());
            return ResponseEntity.internalServerError().body("Error processing update");
        }
    }
}
