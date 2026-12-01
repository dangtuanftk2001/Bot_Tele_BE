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

    /** Bộ Custom Emoji ID chuẩn dùng cho toàn bộ nút inline và nội dung tin nhắn trên Bot. */
    public static final String EMOJI_LOGO = "6075364830854783181";
    public static final String EMOJI_NOTIFY = "5864125355551364392";
    public static final String EMOJI_PRICE = "5197434882321567830";
    public static final String EMOJI_ADD = "5443127283898405358";
    public static final String EMOJI_STOCK = "5229064374403998351";
    public static final String EMOJI_CATEGORY = "5312361253610475399";
    public static final String EMOJI_WALLET = "6088990159334808217";
    public static final String EMOJI_DEPOSIT = "5409048419211682843";
    public static final String EMOJI_HISTORY = "5197269100878907942";
    public static final String EMOJI_BUFF_TOKEN = "5199785165735367039";
    public static final String EMOJI_GUIDE = "6089047892285200811";
    public static final String EMOJI_SUPPORT = "6257917132961483195";
    public static final String EMOJI_BUY = "5240228673738527951";
    public static final String EMOJI_BACK = "5332348837405145999";
    public static final String EMOJI_BANK_TRANSFER = "5332455502917949981";
    public static final String EMOJI_VOUCHER = "5294167145079395967";
    public static final String EMOJI_FREE_CLAIM = "6089193719309801680";
    public static final String EMOJI_CANCEL = "6181467651395558500";
    public static final String EMOJI_TELE = "6181565374786444601";
    public static final String EMOJI_ZALO = "6075384682193626639";
    public static final String EMOJI_WARRANTY_TIERS = "5296265790654264117";
    public static final String EMOJI_WARRANTY_NW = "4956337889593000947";
    public static final String EMOJI_WARRANTY_DAYS = "5348236797606379943";
    public static final String EMOJI_WARRANTY_FULL = "5197288647275071607";
    public static final String EMOJI_DESCRIPTION = "5197269100878907942";
    public static final String EMOJI_DELIVERY_FORMAT = "5992359000107133774";
    public static final String EMOJI_PAYMENT = "5823319287883896508";
    public static final String EMOJI_CHOOSE_CATEGORY = "5463392464314315076";

    /** Custom emoji ID dùng chung cho tất cả nút "Làm mới". */
    public static final String REFRESH_ICON_CUSTOM_EMOJI_ID = "5386367538735104399";

    /** Tạo shortcode [e:ID] để EmojiAwareBotInstanceFactory tự render Custom Emoji trong nội dung tin nhắn. */
    public static String emojiTag(String iconCustomEmojiId) {
        return "[e:" + iconCustomEmojiId + "]";
    }

    public static CustomInlineKeyboardButton emojiButton(String text, String callbackData, String iconCustomEmojiId) {
        CustomInlineKeyboardButton btn = new CustomInlineKeyboardButton();
        btn.setText(text);
        btn.setCallbackData(callbackData);
        btn.setIconCustomEmojiId(iconCustomEmojiId);
        return btn;
    }

    public static CustomInlineKeyboardButton emojiUrlButton(String text, String url, String iconCustomEmojiId) {
        CustomInlineKeyboardButton btn = new CustomInlineKeyboardButton();
        btn.setText(text);
        btn.setUrl(url);
        btn.setIconCustomEmojiId(iconCustomEmojiId);
        return btn;
    }

    public static CustomInlineKeyboardButton buildRefreshButton(String callbackData) {
        return buildRefreshButton(callbackData, false);
    }

    public static CustomInlineKeyboardButton buildRefreshButton(String callbackData, boolean en) {
        return emojiButton(en ? "Refresh" : "Làm mới", callbackData, REFRESH_ICON_CUSTOM_EMOJI_ID);
    }

    public static CustomInlineKeyboardButton buildBackButton(String text, String callbackData) {
        return emojiButton(text, callbackData, EMOJI_BACK);
    }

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
        return buildCategoryMenu(categories, stockResolver, false);
    }

    public static InlineKeyboardMarkup buildCategoryMenu(List<Category> categories,
            ToIntFunction<Category> stockResolver, boolean en) {
        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

        List<InlineKeyboardButton> currentRow = new ArrayList<>();

        for (Category category : categories) {
            int stock = stockResolver.applyAsInt(category);

            CustomInlineKeyboardButton button = new CustomInlineKeyboardButton();
            button.setCallbackData("C_" + category.getId());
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
        actionRow.add(buildRefreshButton("MENU", en));
        rowsInline.add(actionRow);

        markupInline.setKeyboard(rowsInline);
        return markupInline;
    }

    public static InlineKeyboardMarkup buildProductMenu(List<Product> products, Long categoryId,
            ToIntFunction<Product> stockResolver) {
        return buildProductMenu(products, categoryId, stockResolver, false, null, null);
    }

    public static InlineKeyboardMarkup buildProductMenu(List<Product> products, Long categoryId,
            ToIntFunction<Product> stockResolver, boolean includeBuffTokenButton) {
        return buildProductMenu(products, categoryId, stockResolver, includeBuffTokenButton, null, null);
    }

    public static InlineKeyboardMarkup buildProductMenu(List<Product> products, Long categoryId,
            ToIntFunction<Product> stockResolver, boolean includeBuffTokenButton, String buffPriceLabel) {
        return buildProductMenu(products, categoryId, stockResolver, includeBuffTokenButton, buffPriceLabel, null);
    }

    public static InlineKeyboardMarkup buildProductMenu(List<Product> products, Long categoryId,
            ToIntFunction<Product> stockResolver, boolean includeBuffTokenButton, String buffPriceLabel,
            Category category) {
        return buildProductMenu(products, categoryId, stockResolver, includeBuffTokenButton, buffPriceLabel,
                category, null, false);
    }

    public static InlineKeyboardMarkup buildProductMenu(List<Product> products, Long categoryId,
            ToIntFunction<Product> stockResolver, boolean includeBuffTokenButton, String buffPriceLabel,
            Category category, java.util.function.Function<Product, String> priceFormatter, boolean en) {
        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

        if (includeBuffTokenButton) {
            String label = (buffPriceLabel != null && !buffPriceLabel.isBlank())
                    ? "Buff Token Muse AI - " + buffPriceLabel.trim()
                    : "Buff Token Muse AI";
            rowsInline.add(List.of(emojiButton(label, BUFF_TOKEN_CALLBACK, EMOJI_BUFF_TOKEN)));
        }

        List<InlineKeyboardButton> currentRow = new ArrayList<>();

        for (Product product : products) {
            int stock = stockResolver.applyAsInt(product);

            CustomInlineKeyboardButton button = new CustomInlineKeyboardButton();
            String name = product.getName() != null ? product.getName() : (en ? "Product" : "Sản phẩm");
            String priceText = priceFormatter != null
                    ? priceFormatter.apply(product)
                    : (product.getPrice() != null
                            ? String.format("%,dđ", product.getPrice().longValue())
                            : "0đ");
            String baseText = name + " - " + priceText + " (" + stock + ")";
            String prodIcon = BotEmojiUtil.resolveProductIcon(product, category);
            if (BotEmojiUtil.isCustomEmojiId(prodIcon)) {
                button.setText(baseText);
                button.setIconCustomEmojiId(prodIcon);
            } else if (prodIcon != null) {
                button.setText(prodIcon + " " + baseText);
            } else {
                button.setText(baseText);
            }
            button.setCallbackData("P_" + product.getId());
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

        // Hàng điều hướng: Nút Làm mới + Nút Quay lại
        List<InlineKeyboardButton> navRow = new ArrayList<>();

        navRow.add(buildRefreshButton(categoryId != null ? "C_" + categoryId : "ALL_PRODUCTS", en));

        navRow.add(buildBackButton(en ? "Main Menu" : "Menu chính", "MENU"));

        rowsInline.add(navRow);

        markupInline.setKeyboard(rowsInline);
        return markupInline;
    }
}
