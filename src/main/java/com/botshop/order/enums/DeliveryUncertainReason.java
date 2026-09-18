package com.botshop.order.enums;

/**
 * Vì sao một bản ghi DeliveryOutbox bị đánh dấu "không chắc khách đã nhận credential hay chưa".
 * Lưu dạng String trong cột delivery_uncertain_reason để giá trị cũ không chặn việc thêm nguồn mới.
 */
public final class DeliveryUncertainReason {

    /** Lỗi mạng/5xx ngay trong lần gửi: tiến trình vẫn sống nên ghi lại được ngay. */
    public static final String SEND_TIMEOUT_OR_5XX = "SEND_TIMEOUT_OR_5XX";

    /** Lease hết hạn khi bản ghi còn PROCESSING: tiến trình trước đã chết giữa lúc gửi. */
    public static final String LOCK_EXPIRED_WHILE_PROCESSING = "LOCK_EXPIRED_WHILE_PROCESSING";

    private DeliveryUncertainReason() {
    }
}
