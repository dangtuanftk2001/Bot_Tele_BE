package com.botshop.bot.gateway;

import lombok.Value;
import org.telegram.telegrambots.meta.api.objects.Message;

@Value
public class TelegramSendResult {

    public enum Status {
        SUCCESS,
        BOT_NOT_AVAILABLE,
        NETWORK_ERROR,
        RATE_LIMITED,
        SERVER_ERROR,
        PERMANENT_ERROR
    }

    Status status;
    Message message;
    Integer errorCode;
    String errorMessage;

    public boolean isSuccess() {
        return status == Status.SUCCESS;
    }

    public boolean isRetryable() {
        return status == Status.BOT_NOT_AVAILABLE
                || status == Status.NETWORK_ERROR
                || status == Status.RATE_LIMITED
                || status == Status.SERVER_ERROR;
    }

    public static TelegramSendResult ok(Message message) {
        return new TelegramSendResult(Status.SUCCESS, message, null, null);
    }

    public static TelegramSendResult botNotAvailable(String message) {
        return new TelegramSendResult(Status.BOT_NOT_AVAILABLE, null, 503, message);
    }

    public static TelegramSendResult fail(Integer errorCode, String errorMessage) {
        Status status;
        if (errorCode == null) {
            status = Status.NETWORK_ERROR;
        } else if (errorCode == 429) {
            status = Status.RATE_LIMITED;
        } else if (errorCode >= 500) {
            status = Status.SERVER_ERROR;
        } else if (errorCode == 400 || errorCode == 403 || errorCode == 404) {
            status = Status.PERMANENT_ERROR;
        } else {
            status = Status.NETWORK_ERROR;
        }
        return new TelegramSendResult(status, null, errorCode, errorMessage);
    }
}
