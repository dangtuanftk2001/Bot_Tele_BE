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
    // Danh sách email nhận lời mời (QuangTruc ChatGPT Business)
    private String inviteEmails;
    // Phiên gia hạn QuangTruc (1/3/6 tháng)
    private Long renewSupplierId;
    private Long renewProductId;
    private String renewEmail;
    private String renewRemoteOrderId;
    private String renewCurrentExpiresAt;
    private Integer renewMonths;
    private java.math.BigDecimal renewExpectedCostVnd;
    private java.math.BigDecimal renewSellPriceVnd;
    // Phiên Buff Token Muse AI
    private String buffOrdersText;
    private Integer buffTotalBillions;
    private java.math.BigDecimal buffExpectedCostVnd;
    private java.math.BigDecimal buffSellPriceVnd;
    // Phiên nạp USDT (BEP20 / TRC20 / BINANCE)
    private String usdtDepositNetwork;
    private LocalDateTime lastUpdatedAt = LocalDateTime.now();
}
