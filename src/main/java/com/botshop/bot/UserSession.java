package com.botshop.bot;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class UserSession {
    private SessionState state = SessionState.IDLE;
    private Long productId;
    private Integer quantity;
    private String voucherCode;
    // Gắn vào nút thanh toán của tin xác nhận mới nhất: nút ở tin cũ không được mua theo session hiện tại
    private String checkoutNonce;
    // Phiên Buff Token Muse AI
    private String buffOrdersText;
    private Integer buffTotalBillions;
    private java.math.BigDecimal buffExpectedCostVnd;
    private java.math.BigDecimal buffSellPriceVnd;
    private LocalDateTime lastUpdatedAt = LocalDateTime.now();
}
