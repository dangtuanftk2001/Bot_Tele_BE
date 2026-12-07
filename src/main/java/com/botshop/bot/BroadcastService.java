package com.botshop.bot;

import com.botshop.account.repository.AccountRepository;
import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.product.entity.Product;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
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
public class BroadcastService {

    private final TelegramCustomerRepository customerRepository;
    private final TelegramMessageGateway telegramGateway;
    private final AccountRepository accountRepository;

    public BroadcastService(TelegramCustomerRepository customerRepository,
                            TelegramMessageGateway telegramGateway) {
        this(customerRepository, telegramGateway, null);
    }

    @Autowired
    public BroadcastService(TelegramCustomerRepository customerRepository,
                            @Lazy TelegramMessageGateway telegramGateway,
                            @Autowired(required = false) AccountRepository accountRepository) {
        this.customerRepository = customerRepository;
        this.telegramGateway = telegramGateway;
        this.accountRepository = accountRepository;
    }

    @Async
    public void sendBroadcast(String messageText, String imageUrl) {
        sendBroadcast(messageText, imageUrl, null, null);
    }

    @Async
    public void sendBroadcast(String messageText, String imageUrl, Long productId, String buttonText) {
        InlineKeyboardMarkup markup = buildActionButtonMarkup(productId, buttonText, false);
        dispatchBroadcast(null, messageText, imageUrl, markup);
    }

    @Async
    public void sendFlashSaleBroadcast(List<Long> targetTelegramIds, String messageText, String imageUrl,
                                       Long productId, String buttonText) {
        InlineKeyboardMarkup markup = buildActionButtonMarkup(productId, buttonText, true);
        dispatchBroadcast(targetTelegramIds, messageText, imageUrl, markup);
    }

    private InlineKeyboardMarkup buildActionButtonMarkup(Long productId, String buttonText, boolean fallbackMenuButton) {
        String callback = null;
        String label = (buttonText != null && !buttonText.isBlank()) ? buttonText.trim() : null;
        if (productId != null && productId > 0) {
            callback = "BUY_" + productId;
            if (label == null) {
                label = "Mua ngay";
            }
        } else if (fallbackMenuButton) {
            callback = com.botshop.bot.handlers.MenuBotHandler.START_MENU_CALLBACK;
            if (label == null) {
                label = "Xem danh mục ưu đãi";
            }
        }
        if (callback == null) {
            return null;
        }
        CustomInlineKeyboardButton btn = MenuBuilder.emojiButton(label, callback, MenuBuilder.EMOJI_BUY);
        btn.setStyle("success");
        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(List.of(List.of(btn)));
        return markup;
    }

    private void dispatchBroadcast(List<Long> targetTelegramIds, String messageText, String imageUrl,
                                   InlineKeyboardMarkup markup) {
        log.info("Bắt đầu phát sóng thông báo...");
        List<Long> telegramIds = (targetTelegramIds != null)
                ? targetTelegramIds
                : customerRepository.findAllTelegramIds();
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
                    sendPhoto.setPhoto(new InputFile(imageUrl.trim()));
                    sendPhoto.setCaption(messageText);
                    sendPhoto.setParseMode("Markdown");
                    if (markup != null) {
                        sendPhoto.setReplyMarkup(markup);
                    }
                    result = telegramGateway.sendPhoto(sendPhoto);
                    if (!result.isSuccess() && isMarkdownParseError(result.getErrorMessage())) {
                        sendPhoto.setParseMode(null);
                        result = telegramGateway.sendPhoto(sendPhoto);
                    }
                } else {
                    SendMessage message = new SendMessage();
                    message.setChatId(String.valueOf(chatId));
                    message.setText(messageText);
                    message.setParseMode("Markdown");
                    if (markup != null) {
                        message.setReplyMarkup(markup);
                    }
                    result = telegramGateway.sendMessage(message);
                    if (!result.isSuccess() && isMarkdownParseError(result.getErrorMessage())) {
                        message.setParseMode(null);
                        result = telegramGateway.sendMessage(message);
                    }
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

        long priceVal = product.getPrice() != null ? product.getPrice().longValue() : 0L;
        String priceFormatted = String.format(java.util.Locale.US, "%,d", priceVal);
        String productEmoji = BotEmojiUtil.resolveProductMessageEmoji(product, "📦");
        int totalStock = resolveTotalStock(product, newStockCount);
        String safeName = sanitizeMarkdownValue(product.getName() != null ? product.getName() : "Sản phẩm");
        String safeDesc = BotEmojiUtil.formatRichDescription(product.getDescription(), 800);
        String messageText;

        if (customMessage != null && !customMessage.isBlank()) {
            messageText = customMessage
                    .replace("{product_emoji}", productEmoji)
                    .replace("{product_name}", safeName)
                    .replace("{price}", priceFormatted)
                    .replace("{stock_count}", String.valueOf(newStockCount))
                    .replace("{total_stock}", String.valueOf(totalStock))
                    .replace("{description}", safeDesc);
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_NOTIFY)).append(" *THÔNG BÁO CÓ HÀNG MỚI!*\n\n");
            sb.append(productEmoji).append(" *").append(safeName).append("*\n");
            sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE)).append(" Giá bán: *").append(priceFormatted).append(" VNĐ*\n");
            sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_ADD)).append(" Thêm: *+").append(newStockCount).append("* sản phẩm\n");
            sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_STOCK)).append(" Tổng còn: *").append(totalStock).append("* sản phẩm");
            messageText = sb.toString();
        }

        // Tạo bàn phím Inline Keyboard (1 nút Mua ngay màu xanh lá nổi bật, Bot API 9.4)
        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> keyboard = new ArrayList<>();

        List<InlineKeyboardButton> row1 = new ArrayList<>();
        CustomInlineKeyboardButton buyBtn = MenuBuilder.emojiButton(
                "Mua ngay", "BUY_" + product.getId(), MenuBuilder.EMOJI_BUY);
        buyBtn.setStyle("success");
        row1.add(buyBtn);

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
                    if (!result.isSuccess() && isMarkdownParseError(result.getErrorMessage())) {
                        sendPhoto.setParseMode(null);
                        result = telegramGateway.sendPhoto(sendPhoto);
                    }
                } else {
                    SendMessage message = new SendMessage();
                    message.setChatId(String.valueOf(chatId));
                    message.setText(messageText);
                    message.setParseMode("Markdown");
                    message.setReplyMarkup(markup);
                    result = telegramGateway.sendMessage(message);
                    if (!result.isSuccess() && isMarkdownParseError(result.getErrorMessage())) {
                        message.setParseMode(null);
                        result = telegramGateway.sendMessage(message);
                    }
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

    private int resolveTotalStock(Product product, int newStockCount) {
        if ("AUTO".equalsIgnoreCase(product.getDeliveryMode()) && accountRepository != null && product.getId() != null) {
            Long warehouseId = product.resolveWarehouseProductId();
            int available = warehouseId != null
                    ? Math.toIntExact(accountRepository.countByProductIdAndStatus(warehouseId, "AVAILABLE"))
                    : 0;
            return available > 0 ? available : newStockCount;
        }
        return (product.getStockCount() != null && product.getStockCount() > 0)
                ? product.getStockCount()
                : newStockCount;
    }

    private static boolean isMarkdownParseError(String err) {
        if (err == null) return false;
        String lower = err.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("parse") || lower.contains("entities");
    }

    private static String sanitizeMarkdownValue(String raw) {
        if (raw == null || raw.isBlank()) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '_') {
                sb.append(' ');
            } else if ("*`[]".indexOf(c) < 0) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }
}
