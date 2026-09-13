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
            CustomInlineKeyboardButton button = new CustomInlineKeyboardButton();
            button.setCallbackData("C_" + category.getId());

            if (category.getIconCustomEmojiId() != null && !category.getIconCustomEmojiId().isBlank()) {
                button.setText(category.getName());
                button.setIconCustomEmojiId(category.getIconCustomEmojiId());
            } else {
                button.setText("📁 " + category.getName());
            }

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
        // Giữ kiểu cha: generics trong Java là invariant nên không dùng
        // List<List<CustomInlineKeyboardButton>> (sẽ không compile khi gọi setKeyboard).
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

        int columns = resolveColumns(products);
        List<InlineKeyboardButton> currentRow = new ArrayList<>();

        for (Product product : products) {
            int stock = stockResolver.applyAsInt(product);

            CustomInlineKeyboardButton button = new CustomInlineKeyboardButton();
            // Text ngắn gọn: giá và tồn kho đã hiển thị đầy đủ ở màn hình chi tiết khi bấm vào.
            button.setText(product.getName() != null ? product.getName().toUpperCase() : "SẢN PHẨM");
            button.setCallbackData("P_" + product.getId());
            // Bot API 9.4: xanh lá khi còn hàng, đỏ khi hết hàng.
            button.setStyle(stock > 0 ? "success" : "danger");

            if (product.getIconCustomEmojiId() != null && !product.getIconCustomEmojiId().isBlank()) {
                button.setIconCustomEmojiId(product.getIconCustomEmojiId());
            }

            currentRow.add(button);
            if (currentRow.size() == columns) {
                rowsInline.add(currentRow);
                currentRow = new ArrayList<>();
            }
        }
        if (!currentRow.isEmpty()) {
            rowsInline.add(currentRow);
        }

        // Hàng điều hướng: Nút Làm mới + Nút Quay lại (không set style -> giữ màu mặc định)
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

    /**
     * Chọn số cột theo tên sản phẩm dài nhất để chữ không bị cắt trên màn hình điện thoại.
     * Telegram mobile hiển thị được khoảng 10 ký tự mỗi nút khi chia 3 cột.
     */
    private static int resolveColumns(List<Product> products) {
        int longest = products.stream()
                .map(p -> p.getName() == null ? "" : p.getName())
                .mapToInt(String::length)
                .max()
                .orElse(0);
        if (longest <= 10) {
            return 3;
        }
        if (longest <= 16) {
            return 2;
        }
        return 1;
    }
}
