package com.botshop.account.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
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
    
    private String orderCode;

    private LocalDateTime createdAt;
    
    private LocalDateTime soldAt;
}
