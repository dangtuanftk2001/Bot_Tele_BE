package com.botshop.bot.event;

import com.botshop.bot.entity.BotConfigAuditLog;
import com.botshop.bot.repository.BotConfigAuditLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class BotConfigAuditListener {

    private final BotConfigAuditLogRepository auditLogRepository;

    @EventListener
    @Async
    public void onBotConfigChanged(BotConfigChangedEvent event) {
        try {
            BotConfigAuditLog logEntry = BotConfigAuditLog.builder()
                    .botConfigId(event.getBotConfigId())
                    .action(event.getAction())
                    .performedBy(event.getPerformedBy())
                    .details(event.getDetails())
                    .build();
            auditLogRepository.save(logEntry);
            log.info("Saved audit log for Bot Config ID {}: action={}", event.getBotConfigId(), event.getAction());
        } catch (Exception e) {
            log.error("Failed to save bot config audit log: {}", e.getMessage(), e);
        }
    }
}
