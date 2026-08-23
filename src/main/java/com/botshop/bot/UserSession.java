package com.botshop.bot;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class UserSession {
    private SessionState state = SessionState.IDLE;
    private Long productId;
    private Integer quantity;
    private String voucherCode;
    private LocalDateTime lastUpdatedAt = LocalDateTime.now();
}
