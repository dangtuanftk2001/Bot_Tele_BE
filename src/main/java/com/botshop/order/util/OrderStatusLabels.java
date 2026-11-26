package com.botshop.order.util;

/** Nhãn tiếng Việt cho trạng thái đơn hàng, dùng chung cho thông báo Admin và tin nhắn bot. */
public final class OrderStatusLabels {

    private OrderStatusLabels() {
    }

    public static String label(String status) {
        if (status == null)
            return "chưa xác định";
        return switch (status) {
            case "PENDING" -> "chờ thanh toán";
            case "PAID" -> "đã thanh toán";
            case "DELIVERY_PENDING" -> "đang chờ giao hàng";
            case "SUPPLIER_PENDING" -> "đang xử lý từ nguồn hàng";
            case "SUPPLIER_REVIEW_REQUIRED" -> "cần kiểm tra đơn nguồn";
            case "PAID_MANUAL_PENDING" -> "chờ giao hàng thủ công";
            case "DELIVERY_FAILED" -> "giao hàng thất bại";
            case "DELIVERY_REVIEW_REQUIRED" -> "cần kiểm tra giao hàng";
            case "PAID_REVIEW_REQUIRED" -> "cần kiểm tra thanh toán";
            case "COMPLETED" -> "đã hoàn thành";
            case "CANCELLED" -> "đã hủy";
            case "EXPIRED" -> "hết hạn";
            case "CANCELLED_UNDERPAID" -> "đã hủy do thiếu tiền";
            case "REFUNDED" -> "đã hoàn tiền";
            default -> "trạng thái không xác định";
        };
    }
}
