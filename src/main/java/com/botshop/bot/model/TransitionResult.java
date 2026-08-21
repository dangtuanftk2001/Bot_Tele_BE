package com.botshop.bot.model;

import com.botshop.bot.entity.BotConfigEntity;

public record TransitionResult(
        boolean success,
        BotConfigEntity activeEntity,
        String errorMessage,
        boolean rollbackSucceeded
) {
    public static TransitionResult ok(BotConfigEntity entity) {
        return new TransitionResult(true, entity, null, true);
    }

    public static TransitionResult fail(String errorMessage, boolean rollbackSucceeded) {
        return new TransitionResult(false, null, errorMessage, rollbackSucceeded);
    }
}
