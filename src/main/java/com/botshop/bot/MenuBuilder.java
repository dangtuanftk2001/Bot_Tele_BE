package com.botshop.bot;

import com.botshop.category.entity.Category;
import com.botshop.product.entity.Product;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

public class MenuBuilder {

    public static InlineKeyboardMarkup buildCategoryMenu(List<Category> categories) {
        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

        // Nút Tất cả sản phẩm ở đầu
        List<InlineKeyboardButton> allProductsRow = new ArrayList<>();
        InlineKeyboardButton allProductsBtn = new InlineKeyboardButton();
        allProductsBtn.setText("🌟 Tất cả sản phẩm");
        allProductsBtn.setCallbackData("ALL_PRODUCTS");
        allProductsRow.add(allProductsBtn);
        rowsInline.add(allProductsRow);

        for (Category category : categories) {
            List<InlineKeyboardButton> rowInline = new ArrayList<>();
            InlineKeyboardButton button = new InlineKeyboardButton();
            button.setText("📁 " + category.getName());
            button.setCallbackData("C_" + category.getId());
            rowInline.add(button);
            rowsInline.add(rowInline);
        }

        // Nút Làm mới menu danh mục
        List<InlineKeyboardButton> actionRow = new ArrayList<>();
        InlineKeyboardButton refreshBtn = new InlineKeyboardButton();
        refreshBtn.setText("🔄 Làm mới menu");
        refreshBtn.setCallbackData("MENU");
        actionRow.add(refreshBtn);
        rowsInline.add(actionRow);

        markupInline.setKeyboard(rowsInline);
        return markupInline;
    }

    public static InlineKeyboardMarkup buildProductMenu(List<Product> products, Long categoryId,
            ToIntFunction<Product> stockResolver) {
        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

        for (Product product : products) {
            List<InlineKeyboardButton> rowInline = new ArrayList<>();
            InlineKeyboardButton button = new InlineKeyboardButton();
            String formattedPrice = product.getPrice() != null ? String.format("%,d", product.getPrice().longValue()) : "0";
            button.setText("📦 " + product.getName() + " (Còn: " + stockResolver.applyAsInt(product) + ") - " + formattedPrice + "đ");
            button.setCallbackData("P_" + product.getId());
            rowInline.add(button);
            rowsInline.add(rowInline);
        }

        // Hàng điều hướng: Nút Làm mới + Nút Quay lại
        List<InlineKeyboardButton> navRow = new ArrayList<>();
        
        InlineKeyboardButton refreshButton = new InlineKeyboardButton();
        refreshButton.setText("🔄 Làm mới danh sách");
        refreshButton.setCallbackData(categoryId != null ? "C_" + categoryId : "ALL_PRODUCTS");
        navRow.add(refreshButton);

        InlineKeyboardButton backButton = new InlineKeyboardButton();
        backButton.setText("⬅️ Menu chính");
        backButton.setCallbackData("MENU");
        navRow.add(backButton);

        rowsInline.add(navRow);

        markupInline.setKeyboard(rowsInline);
        return markupInline;
    }
}
