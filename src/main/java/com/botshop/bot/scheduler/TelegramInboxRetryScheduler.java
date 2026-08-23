package com.botshop.bot.scheduler;

import com.botshop.bot.BotRuntimeManager;
import com.botshop.bot.BotShopTelegramBot;
import com.botshop.bot.entity.TelegramUpdateInbox;
import com.botshop.bot.repository.TelegramUpdateInboxRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.time.LocalDateTime;
import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class TelegramInboxRetryScheduler {

    private final TelegramUpdateInboxRepository inboxRepository;
    private final BotRuntimeManager botRuntimeManager;
    private final ObjectMapper objectMapper;

    @Scheduled(fixedDelay = 60000)
    public void retryStalledUpdates() {
        BotShopTelegramBot activeBot = botRuntimeManager.getActiveBotInstance();
        if (activeBot == null) return;

        LocalDateTime now = LocalDateTime.now();
        List<TelegramUpdateInbox> stalledList = inboxRepository.findStalledOrFailedUpdates(now, 5);

        for (TelegramUpdateInbox item : stalledList) {
            LocalDateTime newLock = now.plusMinutes(5);
            int claimed = inboxRepository.claimUpdate(item.getUpdateId(), newLock, now);
            if (claimed == 0) continue;

            try {
                Update update = objectMapper.readValue(item.getPayloadJson(), Update.class);
                activeBot.onUpdateReceived(update);
                inboxRepository.updateStatus(item.getUpdateId(), "PROCESSED", null, now);
                log.info("Successfully re-processed stalled Telegram update ID: {}", item.getUpdateId());
            } catch (Exception e) {
                log.warn("Retry failed for Telegram update ID: {}, attempt: {}", item.getUpdateId(), item.getAttempts() + 1);
                inboxRepository.updateStatus(item.getUpdateId(), "FAILED", e.getMessage(), now);
            }
        }
    }
}
