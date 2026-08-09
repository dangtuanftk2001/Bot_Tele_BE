package com.botshop.account.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import java.util.List;

@Getter
@Setter
public class AccountDto {
    private Long id;
    
    @NotNull
    private Long productId;
    
    @NotNull
    private List<String> accountData;
    
    private String status = "AVAILABLE";
    
    private String importSource = "MANUAL";
}

