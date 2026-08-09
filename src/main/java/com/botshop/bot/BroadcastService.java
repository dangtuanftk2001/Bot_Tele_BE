package com.botshop.bot;

import com.botshop.customer.repository.TelegramCustomerRepository;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import java.util.List;

@Service
public class BroadcastService {

    private final TelegramCustomerRepository customerRepository;
    private final BotShopTelegramBot bot;

    public BroadcastService(TelegramCustomerRepository customerRepository, @Lazy BotShopTelegramBot bot) {
        this.customerRepository = customerRepository;
        this.bot = bot;
    }

    @Async
    public void sendBroadcast(String messageText, String imageUrl) {
        System.out.println("Bắt đầu phát sóng thông báo...");
        List<Long> telegramIds = customerRepository.findAllTelegramIds();
        
        int successCount = 0;
        int failCount = 0;

        for (Long chatId : telegramIds) {
            try {
                if (imageUrl != null && !imageUrl.trim().isEmpty()) {
                    SendPhoto sendPhoto = new SendPhoto();
                    sendPhoto.setChatId(String.valueOf(chatId));
                    sendPhoto.setPhoto(new InputFile(imageUrl));
                    sendPhoto.setCaption(messageText);
                    sendPhoto.setParseMode("Markdown");
                    bot.execute(sendPhoto);
                } else {
                    SendMessage message = new SendMessage();
                    message.setChatId(String.valueOf(chatId));
                    message.setText(messageText);
                    message.setParseMode("Markdown");
                    bot.execute(message);
                }
                successCount++;
            } catch (TelegramApiException e) {
                // Ignore specific user errors (e.g. user blocked bot)
                failCount++;
            } catch (Exception e) {
                failCount++;
            }

            // Tiêu chuẩn vàng: Ngủ 35ms để không bị Telegram chặn vì spam (Rate limit: 30 msg/s)
            try {
                Thread.sleep(35);
            } catch (InterruptedException ignored) {}
        }

        System.out.println("Kết thúc phát sóng: Thành công=" + successCount + ", Thất bại=" + failCount);
    }
}
