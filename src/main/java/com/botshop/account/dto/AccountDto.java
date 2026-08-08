package com.botshop.account.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class AccountDto {
    private Long id;
    
    @NotNull
    private Long productId;
    
    @NotBlank
    private String accountData;
    
    private String status = "AVAILABLE";
    
    private String importSource = "MANUAL";
}

