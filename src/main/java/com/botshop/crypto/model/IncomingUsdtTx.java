package com.botshop.crypto.model;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Giao dịch/sự kiện USDT nhận được từ blockchain (BEP20 / TRC20) hoặc Binance Pay.
 * - txHash: định danh duy nhất cho sự kiện (NETWORK:tx_hash:log_index) để hỗ trợ giao dịch batch có nhiều Transfer event.
 * - rawTxHash: mã hash giao dịch gốc trên blockchain / sàn để hiển thị và đối soát.
 */
public record IncomingUsdtTx(
        String txHash,
        String rawTxHash,
        UsdtNetwork network,
        BigDecimal amountUsdt,
        Instant timestamp,
        String note,
        Long blockNumber
) {
    public IncomingUsdtTx(String txHash, String rawTxHash, UsdtNetwork network, BigDecimal amountUsdt, Instant timestamp, String note) {
        this(txHash, rawTxHash, network, amountUsdt, timestamp, note, null);
    }

    public IncomingUsdtTx(String txHash, UsdtNetwork network, BigDecimal amountUsdt, Instant timestamp, String note) {
        this(txHash, txHash, network, amountUsdt, timestamp, note, null);
    }
}
