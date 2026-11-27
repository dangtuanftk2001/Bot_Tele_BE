package com.botshop.bot.gateway;

import com.botshop.bot.BotRuntimeManager;
import com.botshop.bot.BotShopTelegramBot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.BotApiMethod;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

import java.io.Serializable;

@Component
@RequiredArgsConstructor
@Slf4j
public class DefaultTelegramMessageGateway implements TelegramMessageGateway {

    private final BotRuntimeManager runtimeManager;

    @Override
    public TelegramSendResult sendMessage(SendMessage message) {
        BotShopTelegramBot activeBot = runtimeManager.getActiveBotInstance();
        if (activeBot == null) {
            return TelegramSendResult.botNotAvailable("Active Telegram bot instance is not running");
        }
        try {
            Message res = activeBot.execute(message);
            return TelegramSendResult.ok(res);
        } catch (TelegramApiRequestException e) {
            log.warn("Telegram API request error when sending message: code={}, msg={}", e.getErrorCode(), e.getApiResponse());
            return TelegramSendResult.fail(e.getErrorCode(), e.getApiResponse());
        } catch (Exception e) {
            log.error("Telegram unexpected error when sending message", e);
            return TelegramSendResult.fail(null, e.getMessage());
        }
    }

    @Override
    public TelegramSendResult sendPhoto(SendPhoto photo) {
        BotShopTelegramBot activeBot = runtimeManager.getActiveBotInstance();
        if (activeBot == null) {
            return TelegramSendResult.botNotAvailable("Active Telegram bot instance is not running");
        }
        try {
            Message res = com.botshop.bot.EmojiAwareBotInstanceFactory.executePhoto(activeBot, photo);
            return TelegramSendResult.ok(res);
        } catch (TelegramApiRequestException e) {
            log.warn("Telegram API request error when sending photo: code={}, msg={}", e.getErrorCode(), e.getApiResponse());
            return TelegramSendResult.fail(e.getErrorCode(), e.getApiResponse());
        } catch (Exception e) {
            log.error("Telegram unexpected error when sending photo", e);
            return TelegramSendResult.fail(null, e.getMessage());
        }
    }

    @Override
    public <T extends Serializable, Method extends BotApiMethod<T>> T execute(Method method) {
        BotShopTelegramBot activeBot = runtimeManager.getActiveBotInstance();
        if (activeBot == null) {
            throw new IllegalStateException("Active Telegram bot instance is not running");
        }
        try {
            return activeBot.execute(method);
        } catch (Exception e) {
            throw new RuntimeException("Telegram API execute failed: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean deleteMessage(DeleteMessage deleteMessage) {
        BotShopTelegramBot activeBot = runtimeManager.getActiveBotInstance();
        if (activeBot == null) {
            return false;
        }
        try {
            Boolean res = activeBot.execute(deleteMessage);
            return Boolean.TRUE.equals(res);
        } catch (Exception e) {
            log.warn("Telegram deleteMessage failed: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public TelegramSendResult editMessageText(EditMessageText editMessageText) {
        BotShopTelegramBot activeBot = runtimeManager.getActiveBotInstance();
        if (activeBot == null) {
            return TelegramSendResult.botNotAvailable("Active Telegram bot instance is not running");
        }
        try {
            Serializable res = activeBot.execute(editMessageText);
            if (res instanceof Message msg) {
                return TelegramSendResult.ok(msg);
            }
            return TelegramSendResult.ok(null);
        } catch (TelegramApiRequestException e) {
            log.warn("Telegram API request error when editing message text: code={}, msg={}", e.getErrorCode(), e.getApiResponse());
            return TelegramSendResult.fail(e.getErrorCode(), e.getApiResponse());
        } catch (Exception e) {
            log.error("Telegram unexpected error when editing message text", e);
            return TelegramSendResult.fail(null, e.getMessage());
        }
    }
}
