package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.bot.BotEmojiUtil;
import com.botshop.bot.MenuBuilder;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.product.entity.Product;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Dựng nội dung bàn giao (Telegram HTML) dùng chung cho đơn AUTO, MANUAL và lịch sử đơn trên bot.
 * Mọi dữ liệu động (tên sản phẩm, tài khoản, nội dung admin nhập) đều phải đi qua escapeHtml.
 */
@Component
public class DeliveryContentBuilder {

    public static String escapeHtml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    public String orderHeader(OrderTable order) {
        return MenuBuilder.emojiTag(MenuBuilder.EMOJI_HISTORY) + " Mã đơn: <code>" + escapeHtml(order.getOrderCode()) + "</code>\n\n";
    }

    public String buildItemBlock(OrderItem item, List<Account> accounts) {
        StringBuilder sb = new StringBuilder();
        Product product = item.getProduct();

        String formatString = product != null ? product.getAccountFormat() : null;
        String[] schema = (formatString != null && !formatString.trim().isEmpty())
                ? formatString.split("\\|")
                : new String[]{"Tài khoản", "Mật khẩu"};

        String productEmoji = BotEmojiUtil.resolveProductMessageEmoji(product, "📦");
        sb.append(productEmoji).append(" <b>").append(escapeHtml(product != null ? product.getName() : ""))
                .append("</b> (x").append(item.getQuantity());
        if (accounts != null && accounts.size() > item.getQuantity()) {
            sb.append(" + ").append(accounts.size() - item.getQuantity()).append(" tặng kèm");
        }
        sb.append("):\n");

        String displayType = product != null ? product.getDisplayType() : "MULTI_LINE";
        boolean isSingleLine = "RAW".equalsIgnoreCase(displayType) || "SINGLE_LINE".equalsIgnoreCase(displayType);

        for (Account acc : accounts) {
            List<String> dataList = acc.getAccountData() != null ? acc.getAccountData() : List.of();
            if (isSingleLine) {
                String singleLine = String.join("|", dataList);
                sb.append("<code>").append(escapeHtml(singleLine)).append("</code>\n");
            } else {
                for (int j = 0; j < dataList.size(); j++) {
                    String label = j < schema.length ? schema[j] : ("Trường " + (j + 1));
                    sb.append("• <b>").append(escapeHtml(label)).append(":</b> <code>")
                            .append(escapeHtml(dataList.get(j))).append("</code>\n");
                }
                sb.append("\n");
            }
        }

        if (isSingleLine) {
            sb.append("\n");
        }

        appendProductGuide(sb, product);
        return sb.toString();
    }

    public String buildCustomBlock(List<OrderItem> items, String rawContent) {
        StringBuilder sb = new StringBuilder();
        if (items != null) {
            for (OrderItem item : items) {
                Product product = item.getProduct();
                String productEmoji = BotEmojiUtil.resolveProductMessageEmoji(product, "📦");
                sb.append(productEmoji).append(" <b>").append(escapeHtml(product != null ? product.getName() : ""))
                        .append("</b> (x").append(item.getQuantity()).append(")\n");
            }
        }
        sb.append("\n<pre>").append(escapeHtml(rawContent)).append("</pre>\n\n");
        if (items != null) {
            for (OrderItem item : items) {
                appendProductGuide(sb, item.getProduct());
            }
        }
        return sb.toString();
    }

    // Đính kèm Hướng dẫn & Lưu ý sau mua từ mô tả sản phẩm (và thuộc tính bổ sung nếu có)
    private void appendProductGuide(StringBuilder sb, Product product) {
        if (product == null) {
            return;
        }
        String description = product.getDescription() != null ? product.getDescription().trim() : "";
        Map<String, String> attributes = product.getAttributes();
        boolean hasAttributes = attributes != null && attributes.entrySet().stream()
                .anyMatch(e -> e.getKey() != null && !e.getKey().isBlank()
                        && e.getValue() != null && !e.getValue().isBlank());

        if (description.isEmpty() && !hasAttributes) {
            return;
        }

        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_GUIDE)).append(" <b>Hướng dẫn &amp; Lưu ý:</b>\n");

        if (!description.isEmpty()) {
            sb.append(escapeHtml(description)).append("\n");
            if (hasAttributes) {
                sb.append("\n");
            }
        }

        if (hasAttributes) {
            for (Map.Entry<String, String> entry : attributes.entrySet()) {
                if (entry.getKey() == null || entry.getKey().isBlank()
                        || entry.getValue() == null || entry.getValue().isBlank()) {
                    continue;
                }
                String key = escapeHtml(entry.getKey().trim());
                String rawVal = entry.getValue().trim();
                String[] lines = rawVal.split("\\r?\\n");

                if (lines.length > 1) {
                    // Trường hợp nhiều dòng: Hiển thị tên mục rồi xuống dòng các gạch đầu dòng
                    sb.append("• <b>").append(key).append(":</b>\n");
                    for (String line : lines) {
                        String trimmedLine = line.trim();
                        if (trimmedLine.isEmpty()) continue;
                        if (trimmedLine.startsWith("-") || trimmedLine.startsWith("•")
                                || trimmedLine.startsWith("*") || trimmedLine.matches("^\\d+\\..*")) {
                            sb.append(escapeHtml(trimmedLine)).append("\n");
                        } else {
                            sb.append("- ").append(escapeHtml(trimmedLine)).append("\n");
                        }
                    }
                } else {
                    // Trường hợp 1 dòng đơn lẻ
                    sb.append("• <b>").append(key).append(":</b> ").append(escapeHtml(rawVal)).append("\n");
                }
            }
        }
        sb.append("\n");
    }
}
