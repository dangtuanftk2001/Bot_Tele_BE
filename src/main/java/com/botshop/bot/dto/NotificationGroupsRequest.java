package com.botshop.bot.dto;

import lombok.Data;

@Data
public class NotificationGroupsRequest {
    /** Group 1: Đơn cần xử lý (giao thủ công + đơn bị lỗi). Null = dùng Admin Chat ID mặc định. */
    private Long orderActionGroupChatId;
    /** Group 2: Sản phẩm có hàng mới / về thêm ở tất cả nguồn API (kể cả SP chưa bán). */
    private Long supplierStockGroupChatId;
    /** Group 3: Biến động tiền / Ví (nạp tiền, trừ tiền, hoàn tiền, điều chỉnh). */
    private Long walletGroupChatId;
    /** Group 4: Đơn hàng cần gia hạn / sắp hết hạn. */
    private Long renewalGroupChatId;
}
