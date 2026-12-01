package com.botshop.crypto.service;

import com.botshop.crypto.entity.UsdtPaymentRequest;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.scanner.Bep20UsdtScanner;
import com.botshop.crypto.scanner.Trc20UsdtScanner;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class UsdtPaymentServiceTest {

    @Test
    void matchesExactFourDecimalBep20Amount() {
        UsdtPaymentRequest req = UsdtPaymentRequest.builder()
                .requestCode("USDT_12345678")
                .network("BEP20")
                .baseUsdtAmount(new BigDecimal("1.0000"))
                .expectedUsdtAmount(new BigDecimal("1.0095"))
                .createdAt(LocalDateTime.now().minusMinutes(1))
                .build();

        IncomingUsdtTx exactTx = new IncomingUsdtTx("0xabc", UsdtNetwork.BEP20, new BigDecimal("1.009500"), Instant.now(), null);
        IncomingUsdtTx halfUpBaitTx = new IncomingUsdtTx("0xbait", UsdtNetwork.BEP20, new BigDecimal("1.009460"), Instant.now(), null);
        IncomingUsdtTx wrongAmountTx = new IncomingUsdtTx("0xdef", UsdtNetwork.BEP20, new BigDecimal("1.009400"), Instant.now(), null);
        IncomingUsdtTx wrongNetworkTx = new IncomingUsdtTx("0xghi", UsdtNetwork.TRC20, new BigDecimal("1.009500"), Instant.now(), null);
        IncomingUsdtTx oldTx = new IncomingUsdtTx("0xjkl", UsdtNetwork.BEP20, new BigDecimal("1.009500"), Instant.now().minusSeconds(600), null);

        assertTrue(UsdtPaymentService.matches(req, exactTx));
        // Tuyệt đối không làm tròn HALF_UP (1.00946 không được khớp thành 1.0095)
        assertFalse(UsdtPaymentService.matches(req, halfUpBaitTx));
        assertFalse(UsdtPaymentService.matches(req, wrongAmountTx));
        assertFalse(UsdtPaymentService.matches(req, wrongNetworkTx));
        assertFalse(UsdtPaymentService.matches(req, oldTx));
    }

    @Test
    void matchesBinancePayByNoteOrExactAmount() {
        UsdtPaymentRequest req = UsdtPaymentRequest.builder()
                .requestCode("USDT_AABBCCDD")
                .network("BINANCE")
                .baseUsdtAmount(new BigDecimal("10.0000"))
                .expectedUsdtAmount(new BigDecimal("10.0042"))
                .createdAt(LocalDateTime.now().minusSeconds(30))
                .build();

        IncomingUsdtTx byNote = new IncomingUsdtTx("BINANCE_1", UsdtNetwork.BINANCE, new BigDecimal("10.00"), Instant.now(), "pay USDT_AABBCCDD");
        IncomingUsdtTx byNoteUnderpaid = new IncomingUsdtTx("BINANCE_2", UsdtNetwork.BINANCE, new BigDecimal("9.99"), Instant.now(), "USDT_AABBCCDD");
        IncomingUsdtTx byAmount = new IncomingUsdtTx("BINANCE_3", UsdtNetwork.BINANCE, new BigDecimal("10.0042"), Instant.now(), null);

        assertTrue(UsdtPaymentService.matches(req, byNote));
        assertFalse(UsdtPaymentService.matches(req, byNoteUnderpaid));
        assertTrue(UsdtPaymentService.matches(req, byAmount));
    }

    @Test
    void generatesValidPngQrCode() {
        UsdtQrGenerator generator = new UsdtQrGenerator();
        byte[] png = generator.generatePng("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8");
        assertNotNull(png);
        assertTrue(png.length > 100);
        // PNG magic bytes: 89 50 4E 47
        assertEquals((byte) 0x89, png[0]);
        assertEquals((byte) 0x50, png[1]);
        assertEquals((byte) 0x4E, png[2]);
        assertEquals((byte) 0x47, png[3]);
    }

    @Test
    void validatesWalletAddresses() {
        assertNotNull(Bep20UsdtScanner.normalizeEvmAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8"));
        assertNull(Bep20UsdtScanner.normalizeEvmAddress("0x123"));
        assertNotNull(Trc20UsdtScanner.normalizeTronAddress("TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"));
        assertNull(Trc20UsdtScanner.normalizeTronAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8"));
    }
}
