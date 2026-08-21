package com.botshop.order.service;

import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeliveryOutboxWorker {

    private final DeliveryOutboxTxService txService;
    private final TelegramMessageGateway telegramGateway;

    @Scheduled(fixedDelay = 3000)
    public void processOutboxJob() {
        String token = UUID.randomUUID().toString();
        List<DeliveryOutboxTxService.ClaimedOutbox> claims = txService.claimBatch(token);
        if (claims.isEmpty()) return;

        for (DeliveryOutboxTxService.ClaimedOutbox claim : claims) {
            boolean success = false;
            Long messageId = null;
            String errorMsg = null;

            try {
                List<String> messages = buildDeliveryMessages(claim.credentialContent());
                for (String msgText : messages) {
                    SendMessage msg = SendMessage.builder()
                            .chatId(claim.customerTelegramId().toString())
                            .text(msgText)
                            .parseMode("HTML")
                            .build();
                    TelegramSendResult result = telegramGateway.sendMessage(msg);
                    if (!result.isSuccess()) {
                        throw new RuntimeException("Telegram send error: " + result.getErrorMessage());
                    }
                    if (result.getMessage() != null) {
                        messageId = Long.valueOf(result.getMessage().getMessageId());
                    }
                }
                success = true;
            } catch (Exception ex) {
                errorMsg = ex.getMessage();
                log.error("Telegram delivery failed for outbox ID {}: {}", claim.id(), errorMsg);
            }

            txService.completeDelivery(claim.id(), claim.lockToken(), success, messageId, errorMsg);
        }
    }

    private List<String> buildDeliveryMessages(String credentialContent) {
        String header = "🎉 <b>GIAO HÀNG THÀNH CÔNG!</b>\n\n";
        String footer = "\n<i>Cảm ơn bạn đã mua hàng tại Shop!</i>";
        String full = header + (credentialContent != null ? credentialContent : "") + footer;

        if (full.length() <= 3900) {
            return List.of(full);
        }

        List<String> messages = new ArrayList<>();
        String[] lines = (credentialContent != null ? credentialContent : "").split("\n");
        StringBuilder currentChunk = new StringBuilder(header);

        for (String line : lines) {
            if (currentChunk.length() + line.length() + 1 > 3800) {
                messages.add(currentChunk.toString());
                currentChunk = new StringBuilder();
            }
            if (currentChunk.length() > 0) {
                currentChunk.append("\n");
            }
            currentChunk.append(line);
        }

        if (currentChunk.length() > 0) {
            if (currentChunk.length() + footer.length() <= 3900) {
                currentChunk.append(footer);
                messages.add(currentChunk.toString());
            } else {
                messages.add(currentChunk.toString());
                messages.add(footer.trim());
            }
        } else {
            messages.add(footer.trim());
        }

        return messages;
    }
}
