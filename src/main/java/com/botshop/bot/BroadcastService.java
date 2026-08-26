package com.botshop.bot;

import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.product.entity.Product;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;

import java.util.ArrayList;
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
        if (telegramIds == null || telegramIds.isEmpty()) {
            return;
        }
        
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

    @Async
    public void sendProductStockNotification(Product product, int newStockCount) {
        sendProductStockNotification(product, newStockCount, null);
    }

    @Async
    public void sendProductStockNotification(Product product, int newStockCount, String customMessage) {
        if (product == null || newStockCount <= 0) {
            return;
        }

        log.info("Bắt đầu phát sóng thông báo hàng mới về cho sản phẩm ID: {}, số lượng: +{}", product.getId(), newStockCount);
        List<Long> telegramIds = customerRepository.findAllTelegramIds();
        if (telegramIds == null || telegramIds.isEmpty()) {
            return;
        }

        String priceFormatted = String.format("%,d", product.getPrice().longValue());
        String messageText;

        if (customMessage != null && !customMessage.isBlank()) {
            messageText = customMessage
                    .replace("{product_name}", product.getName())
                    .replace("{price}", priceFormatted)
                    .replace("{stock_count}", String.valueOf(newStockCount))
                    .replace("{description}", product.getDescription() != null ? product.getDescription().trim() : "");
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append("🔥 *HÀNG MỚI VỀ / VỪA NẠP THÊM KHO!* 🔥\n\n");
            sb.append("📦 *Sản phẩm:* `").append(product.getName()).append("`\n");
            sb.append("💰 *Giá bán:* `").append(priceFormatted).append("đ`\n");
            sb.append("✨ *Vừa bổ sung:* `+").append(newStockCount).append("` tài khoản có sẵn trong kho!\n");
            if (product.getDescription() != null && !product.getDescription().isBlank()) {
                sb.append("📝 *Mô tả:* _").append(product.getDescription().trim()).append("_\n");
            }
            sb.append("\n👇 *Bấm nút bên dưới để đặt mua ngay:*");
            messageText = sb.toString();
        }

        // Tạo bàn phím Inline Keyboard
        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> keyboard = new ArrayList<>();

        List<InlineKeyboardButton> row1 = new ArrayList<>();
        InlineKeyboardButton buyBtn = new InlineKeyboardButton("🛒 Mua Ngay");
        buyBtn.setCallbackData("BUY_" + product.getId());
        row1.add(buyBtn);

        InlineKeyboardButton menuBtn = new InlineKeyboardButton("📜 Xem Menu");
        menuBtn.setCallbackData("ALL_PRODUCTS");
        row1.add(menuBtn);

        keyboard.add(row1);
        markup.setKeyboard(keyboard);

        int successCount = 0;
        int failCount = 0;

        for (Long chatId : telegramIds) {
            try {
                TelegramSendResult result;
                if (product.getImageUrl() != null && !product.getImageUrl().trim().isEmpty()) {
                    SendPhoto sendPhoto = new SendPhoto();
                    sendPhoto.setChatId(String.valueOf(chatId));
                    sendPhoto.setPhoto(new InputFile(product.getImageUrl().trim()));
                    sendPhoto.setCaption(messageText);
                    sendPhoto.setParseMode("Markdown");
                    sendPhoto.setReplyMarkup(markup);
                    result = telegramGateway.sendPhoto(sendPhoto);
                } else {
                    SendMessage message = new SendMessage();
                    message.setChatId(String.valueOf(chatId));
                    message.setText(messageText);
                    message.setParseMode("Markdown");
                    message.setReplyMarkup(markup);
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

            try {
                Thread.sleep(35);
            } catch (InterruptedException ignored) {}
        }

        log.info("Kết thúc phát sóng hàng mới về sản phẩm [{}]: Thành công={}, Thất bại={}", product.getName(), successCount, failCount);
    }
}
