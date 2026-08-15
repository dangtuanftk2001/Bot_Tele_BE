package com.botshop.order.service;

import com.botshop.bot.BotShopTelegramBot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Message;

import java.util.List;
import java.util.UUID;

@Slf4j
@Service
public class DeliveryOutboxWorker {

    private final DeliveryOutboxTxService txService;
    private final BotShopTelegramBot bot;

    public DeliveryOutboxWorker(DeliveryOutboxTxService txService, @Lazy BotShopTelegramBot bot) {
        this.txService = txService;
        this.bot = bot;
    }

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
                SendMessage msg = SendMessage.builder()
                        .chatId(claim.customerTelegramId().toString())
                        .text("🎉 <b>GIAO HÀNG THÀNH CÔNG!</b>\n\n" + claim.credentialContent() + "<i>Cảm ơn bạn đã mua hàng tại Shop!</i>")
                        .parseMode("HTML")
                        .build();
                Message sentMsg = bot.execute(msg);
                if (sentMsg != null) {
                    messageId = Long.valueOf(sentMsg.getMessageId());
                    success = true;
                }
            } catch (Exception ex) {
                errorMsg = ex.getMessage();
                log.error("Telegram delivery failed for outbox ID {}: {}", claim.id(), errorMsg);
            }

            txService.completeDelivery(claim.id(), claim.lockToken(), success, messageId, errorMsg);
        }
    }
}
