package com.botshop.bot;

import com.botshop.category.entity.Category;
import com.botshop.product.entity.Product;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tiện ích chuẩn hóa & hiển thị Emoji/Icon cố định cho từng Danh mục / Sản phẩm.
 *
 * Hỗ trợ song song cả 2 dạng:
 * 1. Telegram Custom Emoji ID (10-25 chữ số, VD: "5368324170671202286" hoặc "[e:5368324170671202286]"):
 *    - Trên nút bấm Inline: gắn vào field icon_custom_emoji_id (Bot API 9.4).
 *    - Trong nội dung tin nhắn: chuyển thành shortcode "[e:ID]" để EmojiAwareBotInstanceFactory render thành <tg-emoji>.
 * 2. Emoji Unicode thường (VD: "🤖", "🎵", "🎬"):
 *    - Trên nút bấm Inline: ghép thẳng trước tên (không gắn vào icon_custom_emoji_id để tránh lỗi Telegram).
 *    - Trong nội dung tin nhắn: in trực tiếp.
 */
public final class BotEmojiUtil {

    private static final Pattern CUSTOM_ID_PATTERN = Pattern.compile("^\\d{10,25}$");
    private static final Pattern SHORTCODE_PATTERN = Pattern.compile("^\\[e:(\\d{10,25})]$");
    private static final Pattern INLINE_SHORTCODE_PATTERN = Pattern.compile("\\[e:(\\d{10,25})]");

    private BotEmojiUtil() {
    }

    /**
     * Chuẩn hóa nội dung mô tả giàu định dạng (giữ nguyên shortcode custom emoji {@code [e:ID]}
     * và định dạng Markdown như {@code *in đậm*}, {@code _in nghiêng_}) đồng thời cắt gọn an toàn
     * theo độ dài hiển thị thực tế (mỗi {@code [e:ID]} chỉ tính là 1 ký tự hiển thị, không cắt đứt giữa thẻ).
     */
    public static String formatRichDescription(String raw, int maxVisibleChars) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String normalized = raw.replace("\r\n", "\n").trim();
        if (maxVisibleChars <= 0) {
            return normalized;
        }

        Matcher matcher = INLINE_SHORTCODE_PATTERN.matcher(normalized);
        int cursor = 0;
        int visibleCount = 0;
        int cutIndex = -1;

        while (cursor < normalized.length()) {
            boolean matchedEmoji = matcher.find(cursor) && matcher.start() == cursor;
            int tokenEnd = matchedEmoji ? matcher.end() : Character.offsetByCodePoints(normalized, cursor, 1);
            if (visibleCount + 1 > maxVisibleChars) {
                cutIndex = cursor;
                break;
            }
            visibleCount++;
            cursor = tokenEnd;
        }

        if (cutIndex < 0) {
            return normalized;
        }

        String prefix = normalized.substring(0, cutIndex).stripTrailing();
        // Tránh để lại dấu * / _ / ` bị cắt dở ngay cuối chuỗi
        while (!prefix.isEmpty() && "*_`".indexOf(prefix.charAt(prefix.length() - 1)) >= 0) {
            prefix = prefix.substring(0, prefix.length() - 1).stripTrailing();
        }
        return prefix + "...";
    }

    public static String normalizeStoredIcon(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        Matcher shortcode = SHORTCODE_PATTERN.matcher(trimmed);
        if (shortcode.matches()) {
            return shortcode.group(1);
        }
        return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
    }

    public static boolean isCustomEmojiId(String value) {
        return value != null && CUSTOM_ID_PATTERN.matcher(value.trim()).matches();
    }

    public static String toMessageToken(String iconValue, String fallback) {
        String normalized = normalizeStoredIcon(iconValue);
        if (normalized == null) {
            return fallback;
        }
        if (isCustomEmojiId(normalized)) {
            return "[e:" + normalized + "]";
        }
        return normalized;
    }

    /**
     * Lấy giá trị icon thô đã chuẩn hóa cho sản phẩm (Custom Emoji ID hoặc Emoji Unicode thường).
     * Ưu tiên: Icon riêng của sản phẩm -> Icon của Danh mục gắn trên sản phẩm -> Icon của fallbackCategory -> null.
     */
    public static String resolveProductIcon(Product product) {
        return resolveProductIcon(product, null);
    }

    public static String resolveProductIcon(Product product, Category fallbackCategory) {
        if (product != null) {
            String productIcon = normalizeStoredIcon(product.getIconCustomEmojiId());
            if (productIcon != null) {
                return productIcon;
            }
            if (product.getCategory() != null) {
                try {
                    String catIcon = normalizeStoredIcon(product.getCategory().getIconCustomEmojiId());
                    if (catIcon != null) {
                        return catIcon;
                    }
                } catch (Exception ignored) {
                    // Tránh LazyInitializationException khi gọi ngoài session Hibernate
                }
            }
        }
        if (fallbackCategory != null) {
            String fallbackIcon = normalizeStoredIcon(fallbackCategory.getIconCustomEmojiId());
            if (fallbackIcon != null) {
                return fallbackIcon;
            }
        }
        return null;
    }

    /**
     * Lấy emoji đại diện cho sản phẩm để hiển thị trong tin nhắn (Broadcast hàng mới về, Chi tiết sản phẩm...).
     * Ưu tiên: Icon riêng của sản phẩm -> Icon của Danh mục chứa sản phẩm -> fallback (VD: "📦").
     */
    public static String resolveProductMessageEmoji(Product product, String fallback) {
        String icon = resolveProductIcon(product);
        return icon != null ? toMessageToken(icon, fallback) : fallback;
    }
}
