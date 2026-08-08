package com.botshop.bot;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class UserSession {
    private SessionState state = SessionState.IDLE;
    private Long productId;
    private Integer quantity;
    private LocalDateTime lastUpdatedAt = LocalDateTime.now();
}
