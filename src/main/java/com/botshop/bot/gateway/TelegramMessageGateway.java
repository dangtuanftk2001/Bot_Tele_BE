package com.botshop.bot.gateway;

import org.telegram.telegrambots.meta.api.methods.BotApiMethod;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;

import java.io.Serializable;

public interface TelegramMessageGateway {
    TelegramSendResult sendMessage(SendMessage message);
    TelegramSendResult sendPhoto(SendPhoto photo);
    <T extends Serializable, Method extends BotApiMethod<T>> T execute(Method method);
    boolean deleteMessage(DeleteMessage deleteMessage);
    TelegramSendResult editMessageText(EditMessageText editMessageText);
}
