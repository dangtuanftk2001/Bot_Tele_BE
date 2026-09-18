package com.botshop.order.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeliveryOutboxWorker {

    private final DeliveryOutboxTxService txService;
    private final TelegramDeliverySender deliverySender;

    @Scheduled(fixedDelay = 3000)
    public void processOutboxJob() {
        String token = UUID.randomUUID().toString();
        List<DeliveryOutboxTxService.ClaimedOutbox> claims = txService.claimBatch(token);
        if (claims.isEmpty()) return;

        for (DeliveryOutboxTxService.ClaimedOutbox claim : claims) {
            boolean success = false;
            Long messageId = null;
            String errorMsg = null;
            boolean uncertain = false;

            try {
                // Gia hạn lease trước từng phần nội dung: lease 5 phút >> 60s socket timeout của một
                // message, nên worker khác không thể cướp bản ghi mà worker này vẫn đang gửi.
                TelegramDeliverySender.SendGuard guard = () -> txService.renewLease(claim.id(), claim.lockToken());
                TelegramDeliverySender.Result result = deliverySender.sendDelivery(
                        claim.customerTelegramId(), claim.credentialContent(), guard);
                success = result.success();
                messageId = result.lastMessageId();
                errorMsg = result.error();
                uncertain = result.uncertain();
                if (!success) {
                    log.error("Telegram delivery failed for outbox ID {}: {}", claim.id(), errorMsg);
                }
            } catch (Exception ex) {
                // Không rõ lỗi xảy ra trước hay sau khi Telegram nhận tin
                errorMsg = ex.getMessage();
                uncertain = true;
                log.error("Telegram delivery failed for outbox ID {}: {}", claim.id(), errorMsg);
            }

            txService.completeDelivery(claim.id(), claim.lockToken(), success, messageId, errorMsg, uncertain);
        }
    }
}
