package com.botshop.bot;

import lombok.Data;

@Data
public class BroadcastRequest {
    private String message;
    private String imageUrl;
    /** Tùy chọn: gắn nút xanh "Mua ngay" trỏ thẳng vào sản phẩm này (callback BUY_{productId}). */
    private Long productId;
    /** Tùy chọn: chữ hiển thị trên nút bấm (mặc định "Mua ngay"). */
    private String buttonText;
}
