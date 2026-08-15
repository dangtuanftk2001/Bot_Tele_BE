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
    public ResponseEntity<String> onUpdateReceived(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secretToken,
            @RequestBody Update update) {
        if (!botConfig.isWebhookEnabled()) {
            return ResponseEntity.badRequest().body("Webhook is currently disabled in configuration");
        }

        String expectedSecret = botConfig.getWebhookSecretToken();
        if (expectedSecret == null || expectedSecret.trim().isEmpty()) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)
                    .body("Webhook secret token is not configured on server");
        }

        if (secretToken == null || !secretToken.equals(expectedSecret.trim())) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.UNAUTHORIZED)
                    .body("Invalid Telegram Webhook Secret Token");
        }
        
        try {
            bot.onUpdateReceived(update);
            return ResponseEntity.ok("OK");
        } catch (Exception e) {
            System.err.println("Lỗi xử lý webhook Telegram: " + e.getMessage());
            return ResponseEntity.internalServerError().body("Error processing update");
        }
    }
}
