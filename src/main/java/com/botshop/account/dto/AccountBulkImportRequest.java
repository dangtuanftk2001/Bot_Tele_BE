package com.botshop.account.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
public class AccountBulkImportRequest {
    @NotNull
    private Long productId;
    
    @NotEmpty
    private List<List<String>> accountDataList;

    private Boolean notifyCustomers = false;

    private String customMessage;
}

