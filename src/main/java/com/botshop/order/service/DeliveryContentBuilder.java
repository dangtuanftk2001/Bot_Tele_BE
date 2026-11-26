package com.botshop.order.service;

import com.botshop.account.entity.Account;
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
        return "🧾 Mã đơn: <code>" + escapeHtml(order.getOrderCode()) + "</code>\n\n";
    }

    public String buildItemBlock(OrderItem item, List<Account> accounts) {
        StringBuilder sb = new StringBuilder();
        Product product = item.getProduct();

        String formatString = product != null ? product.getAccountFormat() : null;
        String[] schema = (formatString != null && !formatString.trim().isEmpty())
                ? formatString.split("\\|")
                : new String[]{"Tài khoản", "Mật khẩu"};

        sb.append("📦 <b>").append(escapeHtml(product != null ? product.getName() : ""))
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
                sb.append("📦 <b>").append(escapeHtml(item.getProduct() != null ? item.getProduct().getName() : ""))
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

    // Đính kèm Hướng dẫn & Lưu ý sau mua của sản phẩm (nếu có cấu hình)
    private void appendProductGuide(StringBuilder sb, Product product) {
        Map<String, String> attributes = product != null ? product.getAttributes() : null;
        if (attributes == null || attributes.isEmpty()) {
            return;
        }
        sb.append("📌 <b>Hướng dẫn & Lưu ý:</b>\n");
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
        sb.append("\n");
    }
}
