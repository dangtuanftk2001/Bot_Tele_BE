package com.botshop.crypto.model;

/**
 * Ba chế độ tần suất quét thích ứng (Adaptive Polling) độc lập cho từng mạng USDT.
 * Thứ tự ưu tiên: ACTIVE > RECOVERY > IDLE.
 */
public enum UsdtPollingMode {
    ACTIVE,
    RECOVERY,
    IDLE
}
