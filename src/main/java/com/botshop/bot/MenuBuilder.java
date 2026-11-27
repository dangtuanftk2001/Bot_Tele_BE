package com.botshop.bot;

import com.botshop.category.entity.Category;
import com.botshop.product.entity.Product;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

public class MenuBuilder {

    /** Callback để mở luồng Buff Token Muse AI ngay trong danh mục sản phẩm. */
    public static final String BUFF_TOKEN_CALLBACK = "BUFF_TOKEN_START";

    /** Menu danh mục xếp 2 cột; danh mục lẻ cuối nằm riêng một hàng. */
    private static final int CATEGORY_COLUMNS = 2;

    /**
     * Menu sản phẩm xếp 1 cột. Tên sản phẩm dài hơn tên danh mục và còn nối thêm "(số)",
     * xếp 2 cột thì Telegram cắt chữ đúng chỗ con số tồn kho.
     */
    private static final int PRODUCT_COLUMNS = 1;

    /**
     * Menu danh mục. Không còn nút "Tất cả sản phẩm": callback ALL_PRODUCTS vẫn được giữ
     * nguyên trong dispatcher và trong nút "📜 Xem Menu" của broadcast, chỉ là không hiện
     * trên màn hình này nữa.
     */
    public static InlineKeyboardMarkup buildCategoryMenu(List<Category> categories,
            ToIntFunction<Category> stockResolver) {
        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

        List<InlineKeyboardButton> currentRow = new ArrayList<>();

        for (Category category : categories) {
            int stock = stockResolver.applyAsInt(category);

            CustomInlineKeyboardButton button = new CustomInlineKeyboardButton();
            button.setCallbackData("C_" + category.getId());
            // Bot API 9.4: CHỈ tô đỏ khi hết sạch hàng. Còn hàng thì để style null —
            // @JsonInclude(NON_NULL) trên CustomInlineKeyboardButton bỏ hẳn field khỏi JSON
            // nên Telegram dùng màu mặc định. Đỏ là tín hiệu duy nhất trên bàn phím.
            if (stock <= 0) {
                button.setStyle("danger");
            }

            String label = category.getName() + " (" + stock + ")";
            String catIcon = BotEmojiUtil.normalizeStoredIcon(category.getIconCustomEmojiId());
            if (BotEmojiUtil.isCustomEmojiId(catIcon)) {
                button.setText(label);
                button.setIconCustomEmojiId(catIcon);
            } else if (catIcon != null) {
                button.setText(catIcon + " " + label);
            } else {
                button.setText("📁 " + label);
            }

            currentRow.add(button);
            if (currentRow.size() == CATEGORY_COLUMNS) {
                rowsInline.add(currentRow);
                currentRow = new ArrayList<>();
            }
        }
        if (!currentRow.isEmpty()) {
            rowsInline.add(currentRow);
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
        return buildProductMenu(products, categoryId, stockResolver, false, null);
    }

    public static InlineKeyboardMarkup buildProductMenu(List<Product> products, Long categoryId,
            ToIntFunction<Product> stockResolver, boolean includeBuffTokenButton) {
        return buildProductMenu(products, categoryId, stockResolver, includeBuffTokenButton, null);
    }

    public static InlineKeyboardMarkup buildProductMenu(List<Product> products, Long categoryId,
            ToIntFunction<Product> stockResolver, boolean includeBuffTokenButton, String buffPriceLabel) {
        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        // Giữ kiểu cha: generics trong Java là invariant nên không dùng
        // List<List<CustomInlineKeyboardButton>> (sẽ không compile khi gọi setKeyboard).
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

        if (includeBuffTokenButton) {
            InlineKeyboardButton buffButton = new InlineKeyboardButton();
            String label = (buffPriceLabel != null && !buffPriceLabel.isBlank())
                    ? "⚡ Buff Token Muse AI - " + buffPriceLabel.trim()
                    : "⚡ Buff Token Muse AI";
            buffButton.setText(label);
            buffButton.setCallbackData(BUFF_TOKEN_CALLBACK);
            rowsInline.add(List.of(buffButton));
        }

        List<InlineKeyboardButton> currentRow = new ArrayList<>();

        for (Product product : products) {
            int stock = stockResolver.applyAsInt(product);

            CustomInlineKeyboardButton button = new CustomInlineKeyboardButton();
            // Hiển thị tên sản phẩm kèm giá bán và tồn kho ngay trên danh sách danh mục.
            String name = product.getName() != null ? product.getName() : "Sản phẩm";
            String priceText = product.getPrice() != null
                    ? String.format("%,dđ", product.getPrice().longValue())
                    : "0đ";
            String baseText = name + " - " + priceText + " (" + stock + ")";
            String prodIcon = BotEmojiUtil.normalizeStoredIcon(product.getIconCustomEmojiId());
            if (BotEmojiUtil.isCustomEmojiId(prodIcon)) {
                button.setText(baseText);
                button.setIconCustomEmojiId(prodIcon);
            } else if (prodIcon != null) {
                button.setText(prodIcon + " " + baseText);
            } else {
                button.setText(baseText);
            }
            button.setCallbackData("P_" + product.getId());
            // Chỉ tô đỏ khi hết hàng; còn hàng để màu mặc định (xem chú thích ở buildCategoryMenu).
            if (stock <= 0) {
                button.setStyle("danger");
            }

            currentRow.add(button);
            if (currentRow.size() == PRODUCT_COLUMNS) {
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
}
