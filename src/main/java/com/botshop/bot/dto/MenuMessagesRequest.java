package com.botshop.bot.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Yêu cầu cập nhật tin nhắn menu danh mục và danh sách sản phẩm thuộc danh mục.
 * Không kèm adminPassword: đây là nội dung hiển thị cho khách, không phải bí mật bot.
 */
@Data
public class MenuMessagesRequest {

    /** Tin nhắn khi khách bấm "🛒 Xem sản phẩm" (/menu). null hoặc rỗng = khôi phục mặc định. */
    @Size(max = 4096, message = "Tin nhắn menu danh mục không được vượt quá 4096 ký tự")
    private String categoryMenuMessage;

    /**
     * Tin nhắn khi khách chọn 1 danh mục sản phẩm. Hỗ trợ biến {categoryName}.
     * null hoặc rỗng = khôi phục mặc định.
     */
    @Size(max = 4096, message = "Tin nhắn danh sách sản phẩm không được vượt quá 4096 ký tự")
    private String categoryProductsMessage;
}
