package com.botshop.bot;

import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.customer.repository.TelegramCustomerRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.objects.InputFile;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class BroadcastService {

    private final TelegramCustomerRepository customerRepository;
    private final TelegramMessageGateway telegramGateway;

    @Async
    public void sendBroadcast(String messageText, String imageUrl) {
        log.info("Bắt đầu phát sóng thông báo...");
        List<Long> telegramIds = customerRepository.findAllTelegramIds();
        
        int successCount = 0;
        int failCount = 0;

        for (Long chatId : telegramIds) {
            try {
                TelegramSendResult result;
                if (imageUrl != null && !imageUrl.trim().isEmpty()) {
                    SendPhoto sendPhoto = new SendPhoto();
                    sendPhoto.setChatId(String.valueOf(chatId));
                    sendPhoto.setPhoto(new InputFile(imageUrl));
                    sendPhoto.setCaption(messageText);
                    sendPhoto.setParseMode("Markdown");
                    result = telegramGateway.sendPhoto(sendPhoto);
                } else {
                    SendMessage message = new SendMessage();
                    message.setChatId(String.valueOf(chatId));
                    message.setText(messageText);
                    message.setParseMode("Markdown");
                    result = telegramGateway.sendMessage(message);
                }
                if (result.isSuccess()) {
                    successCount++;
                } else {
                    failCount++;
                }
            } catch (Exception e) {
                failCount++;
            }

            // Rate limit delay: 35ms per message
            try {
                Thread.sleep(35);
            } catch (InterruptedException ignored) {}
        }

        log.info("Kết thúc phát sóng: Thành công={}, Thất bại={}", successCount, failCount);
    }
}
