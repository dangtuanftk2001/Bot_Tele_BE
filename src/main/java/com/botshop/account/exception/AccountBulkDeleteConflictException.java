package com.botshop.account.exception;

import com.botshop.account.dto.AccountDeleteConflictDto;
import lombok.Getter;

import java.util.List;

@Getter
public class AccountBulkDeleteConflictException extends RuntimeException {

    private final List<Long> missingIds;
    private final List<AccountDeleteConflictDto> conflicts;

    public AccountBulkDeleteConflictException(List<Long> missingIds, List<AccountDeleteConflictDto> conflicts) {
        super("Một số account không còn đủ điều kiện để xóa");
        this.missingIds = missingIds;
        this.conflicts = conflicts;
    }
}
