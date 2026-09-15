package com.botshop.account.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AccountImportLogTest {

    @Test
    @DisplayName("Builder không set bộ đếm: mặc định 0 (cột NOT NULL), như AccountImportService đang dùng")
    void builderWithoutCounts_shouldDefaultToZero() {
        AccountImportLog log = AccountImportLog.builder()
                .source("EXCEL")
                .totalRows(10)
                .status("PROCESSING")
                .build();

        assertEquals(10, log.getTotalRows());
        assertEquals(0, log.getSuccessCount());
        assertEquals(0, log.getErrorCount());
    }
}
