package com.botshop.account.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class AccountServiceFingerprintTest {

    @Test
    void fingerprintIsStableAfterTrimming() {
        assertEquals(
                AccountService.calculateFingerprint(List.of(" user@example.com ", " secret ")),
                AccountService.calculateFingerprint(List.of("user@example.com", "secret"))
        );
    }

    @Test
    void fingerprintCannotCollideByEmbeddingTheOldSeparator() {
        assertNotEquals(
                AccountService.calculateFingerprint(List.of("a|b", "c")),
                AccountService.calculateFingerprint(List.of("a", "b|c"))
        );
    }
}
