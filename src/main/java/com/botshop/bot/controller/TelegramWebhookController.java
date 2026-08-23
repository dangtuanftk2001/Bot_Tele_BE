package com.botshop.bot.controller;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotRuntimeManager;
import com.botshop.bot.BotShopTelegramBot;
import com.botshop.bot.model.ActiveBotConfigSnapshot;
import com.botshop.bot.model.BotMode;
import com.botshop.bot.repository.TelegramUpdateInboxRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/v1/telegram")
@RequiredArgsConstructor
@Slf4j
public class TelegramWebhookController {

    private final BotConfig botConfig;
    private final BotRuntimeManager botRuntimeManager;
    private final TelegramUpdateInboxRepository inboxRepository;
    private final ObjectMapper objectMapper;

    @PostMapping("/webhook")
    public ResponseEntity<String> onWebhookUpdate(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secretToken,
            @RequestBody String rawPayload) {

        ActiveBotConfigSnapshot snapshot = botConfig.getSnapshot();
        if (snapshot == null || snapshot.getMode() != BotMode.WEBHOOK) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("Webhook is not active");
        }

        if (secretToken == null || snapshot.getWebhookSecretPlain() == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        byte[] expected = snapshot.getWebhookSecretPlain().getBytes(StandardCharsets.UTF_8);
        byte[] actual = secretToken.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        Long updateId = null;
        try {
            Update update = objectMapper.readValue(rawPayload, Update.class);
            updateId = (long) update.getUpdateId();

            LocalDateTime now = LocalDateTime.now();
            inboxRepository.insertIgnoreUpdate(updateId, rawPayload, now);

            LocalDateTime lockedUntil = now.plusMinutes(5);
            int claimed = inboxRepository.claimUpdate(updateId, lockedUntil, now);

            if (claimed == 0) {
                return ResponseEntity.ok("ALREADY_PROCESSED_OR_PROCESSING");
            }

            BotShopTelegramBot activeBot = botRuntimeManager.getActiveBotInstance();
            if (activeBot != null) {
                activeBot.onUpdateReceived(update);
                inboxRepository.updateStatus(updateId, "PROCESSED", null, now);
                return ResponseEntity.ok("OK");
            } else {
                inboxRepository.updateStatus(updateId, "FAILED", "Active bot instance is null", now);
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("Bot not initialized");
            }

        } catch (Exception e) {
            log.error("Error processing Telegram webhook update", e);
            if (updateId != null) {
                try {
                    inboxRepository.updateStatus(updateId, "FAILED", e.getMessage(), LocalDateTime.now());
                } catch (Exception ignored) {
                }
            }
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Processing Error");
        }
    }
}
