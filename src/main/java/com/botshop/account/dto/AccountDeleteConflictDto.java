package com.botshop.account.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class AccountDeleteConflictDto {

    private Long id;
    private String status;
    private String reason;
}
