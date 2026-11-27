package com.botshop.account.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.util.List;
import java.time.LocalDateTime;

@Getter
@Setter
public class AccountDto {
    private Long id;
    
    @NotNull
    private Long productId;

    private String productName;
    
    @NotNull
    private List<String> accountData;
    
    private String credentialFingerprint;

    private String status = "AVAILABLE";
    
    private String importSource = "MANUAL";

    /** Giá vốn nhập kho của tài khoản (VNĐ). */
    @PositiveOrZero(message = "Giá vốn không được là số âm")
    private BigDecimal costPrice;

    private String orderCode;

    private LocalDateTime createdAt;
    
    private LocalDateTime soldAt;
}
