package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.product.entity.Product;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryContentBuilderTest {

    private final DeliveryContentBuilder builder = new DeliveryContentBuilder();

    private OrderItem item(String displayType) {
        Product product = Product.builder()
                .name("Netflix <Premium> & Co")
                .accountFormat("Email|Mật khẩu")
                .displayType(displayType)
                .build();
        return OrderItem.builder().id(1L).product(product).quantity(1).build();
    }

    @Test
    @DisplayName("Escape ký tự đặc biệt trong tên sản phẩm và mật khẩu (MULTI_LINE)")
    void buildItemBlock_shouldEscapeHtmlInMultiLine() {
        Account acc = Account.builder().accountData(List.of("a@b.com", "Acc123|Pass<xyz>&1")).build();

        String html = builder.buildItemBlock(item("MULTI_LINE"), List.of(acc));

        assertTrue(html.contains("Netflix &lt;Premium&gt; &amp; Co"));
        assertTrue(html.contains("<code>Acc123|Pass&lt;xyz&gt;&amp;1</code>"));
        assertFalse(html.contains("<xyz>"));
    }

    @Test
    @DisplayName("Escape ký tự đặc biệt khi hiển thị một dòng (SINGLE_LINE)")
    void buildItemBlock_shouldEscapeHtmlInSingleLine() {
        Account acc = Account.builder().accountData(List.of("user", "p<a>ss&")).build();

        String html = builder.buildItemBlock(item("SINGLE_LINE"), List.of(acc));

        assertTrue(html.contains("<code>user|p&lt;a&gt;ss&amp;</code>"));
    }

    @Test
    @DisplayName("Nội dung CUSTOM do Admin nhập phải được escape trong thẻ <pre>")
    void buildCustomBlock_shouldEscapeAdminContent() {
        String html = builder.buildCustomBlock(List.of(item("MULTI_LINE")), "<script>alert(1)</script> & link");

        assertTrue(html.contains("<pre>&lt;script&gt;alert(1)&lt;/script&gt; &amp; link</pre>"));
        assertFalse(html.contains("<script>"));
    }

    @Test
    @DisplayName("Header chứa mã đơn đã escape")
    void orderHeader_shouldContainOrderCode() {
        OrderTable order = OrderTable.builder().orderCode("ORD_A1B2C3D4").build();
        assertEquals("🧾 Mã đơn: <code>ORD_A1B2C3D4</code>\n\n", builder.orderHeader(order));
    }
}
