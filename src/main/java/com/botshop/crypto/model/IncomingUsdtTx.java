package com.botshop.crypto.model;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Giao dịch USDT nhận được từ blockchain (BEP20 / TRC20) hoặc Binance Pay.
 */
public record IncomingUsdtTx(
        String txHash,
        UsdtNetwork network,
        BigDecimal amountUsdt,
        Instant timestamp,
        String note
) {}
