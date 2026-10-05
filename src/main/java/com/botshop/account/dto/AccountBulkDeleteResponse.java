package com.botshop.account.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;

@Data
@AllArgsConstructor
public class AccountBulkDeleteResponse {

    private int deletedCount;
    private List<Long> deletedIds;
}
