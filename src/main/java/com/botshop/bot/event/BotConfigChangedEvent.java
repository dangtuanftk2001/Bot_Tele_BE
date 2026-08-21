package com.botshop.bot.event;

import lombok.Getter;
import org.springframework.context.ApplicationEvent;

@Getter
public class BotConfigChangedEvent extends ApplicationEvent {

    private final Long botConfigId;
    private final String action;
    private final String performedBy;
    private final String details;

    public BotConfigChangedEvent(Object source, Long botConfigId, String action, String performedBy, String details) {
        super(source);
        this.botConfigId = botConfigId;
        this.action = action;
        this.performedBy = performedBy;
        this.details = details;
    }
}
