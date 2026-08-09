package com.botshop.bot.handlers;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.bot.MenuBuilder;
import com.botshop.bot.SessionState;
import com.botshop.bot.UserSession;
import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;

@Component
public class ProductBotHandler {

    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final BotMessageSender messageSender;
    private final BotSessionService sessionService;

    public ProductBotHandler(CategoryRepository categoryRepository, ProductRepository productRepository,
            BotMessageSender messageSender, BotSessionService sessionService) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.messageSender = messageSender;
        this.sessionService = sessionService;
    }

    public void sendMenu(AbsSender sender, long chatId) {
        List<Category> categories = categoryRepository.findByIsActiveTrueOrderBySortOrderAsc();
        if (categories.isEmpty()) {
            messageSender.sendMessageToUser(sender, chatId, "Hiện tại cửa hàng chưa có danh mục nào.");
            return;
        }

        InlineKeyboardMarkup markup = MenuBuilder.buildCategoryMenu(categories);
        org.telegram.telegrambots.meta.api.methods.send.SendMessage message = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText("Vui lòng chọn danh mục bạn quan tâm 👇");
        message.setReplyMarkup(markup);

        try {
            sender.execute(message);
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            System.err.println("Lỗi gửi menu: " + e.getMessage());
        }
    }

    public void handleCategorySelection(AbsSender sender, long chatId, long messageId, String callData) {
        if (callData.equals("MENU")) {
            List<Category> categories = categoryRepository.findByIsActiveTrueOrderBySortOrderAsc();
            InlineKeyboardMarkup markup = MenuBuilder.buildCategoryMenu(categories);
            messageSender.editMessage(sender, chatId, messageId, "Vui lòng chọn danh mục bạn quan tâm 👇", markup);
        } else if (callData.equals("ALL_PRODUCTS")) {
            List<Product> products = productRepository.findByIsActiveTrue();
            if (products.isEmpty()) {
                messageSender.editMessage(sender, chatId, messageId, "Cửa hàng hiện chưa có sản phẩm nào.",
                        MenuBuilder.buildProductMenu(products, null));
            } else {
                InlineKeyboardMarkup markup = MenuBuilder.buildProductMenu(products, null);
                messageSender.editMessage(sender, chatId, messageId, "Dưới đây là tất cả các sản phẩm đang bán:",
                        markup);
            }
        } else if (callData.startsWith("C_")) {
            Long categoryId = Long.parseLong(callData.substring(2));
            List<Product> products = productRepository.findByCategoryIdAndIsActiveTrue(categoryId);
            if (products.isEmpty()) {
                messageSender.editMessage(sender, chatId, messageId, "Danh mục này hiện chưa có sản phẩm nào.",
                        MenuBuilder.buildProductMenu(products, categoryId));
            } else {
                InlineKeyboardMarkup markup = MenuBuilder.buildProductMenu(products, categoryId);
                messageSender.editMessage(sender, chatId, messageId, "Dưới đây là các sản phẩm thuộc danh mục này:",
                        markup);
            }
        }
    }

    public void handleProductSelection(AbsSender sender, long chatId, long messageId, String callData) {
        if (callData.startsWith("P_")) {
            Long productId = Long.parseLong(callData.substring(2));
            Product product = productRepository.findById(productId).orElse(null);
            if (product != null) {
                String text = "📦 **" + product.getName() + "**\n\n" + "💰 Giá: " + product.getPrice() + "đ\n"
                        + "📦 Còn lại: " + product.getStockCount() + "\n\n" + "Chi tiết: "
                        + (product.getDescription() != null ? product.getDescription() : "Không có mô tả.");

                InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
                List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

                // Nút Mua ngay
                List<InlineKeyboardButton> buyRow = new ArrayList<>();
                InlineKeyboardButton buyButton = new InlineKeyboardButton();
                buyButton.setText("🛒 Mua Ngay");
                buyButton.setCallbackData("BUY_" + product.getId());
                buyRow.add(buyButton);
                rowsInline.add(buyRow);

                // Nút Quay lại
                List<InlineKeyboardButton> backRow = new ArrayList<>();
                InlineKeyboardButton backButton = new InlineKeyboardButton();
                backButton.setText("⬅️ Quay lại danh sách");
                if (product.getCategory() != null) {
                    backButton.setCallbackData("C_" + product.getCategory().getId());
                } else {
                    backButton.setCallbackData("MENU");
                }
                backRow.add(backButton);
                rowsInline.add(backRow);
                markupInline.setKeyboard(rowsInline);

                messageSender.editMessage(sender, chatId, messageId, text, markupInline);
            }
        }
    }

    public void handleBuyProduct(AbsSender sender, long chatId, String callData) {
        Long productId = Long.parseLong(callData.substring(4));
        UserSession session = sessionService.getSession(chatId);
        session.setState(SessionState.AWAITING_QUANTITY);
        session.setProductId(productId);
        sessionService.updateSession(chatId, session);

        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();
        List<InlineKeyboardButton> row1 = new ArrayList<>();
        InlineKeyboardButton cancelBtn = new InlineKeyboardButton();
        cancelBtn.setText("❌ Hủy");
        cancelBtn.setCallbackData("PAY_CANCEL");
        row1.add(cancelBtn);
        rowsInline.add(row1);
        markupInline.setKeyboard(rowsInline);

        org.telegram.telegrambots.meta.api.methods.send.SendMessage message = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText("Vui lòng nhắn tin cho Bot số lượng bạn muốn mua (Ví dụ: 1):");
        message.setParseMode("Markdown");
        message.setReplyMarkup(markupInline);
        try {
            sender.execute(message);
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            System.err.println("Lỗi gửi tin nhắn: " + e.getMessage());
        }
    }
}
