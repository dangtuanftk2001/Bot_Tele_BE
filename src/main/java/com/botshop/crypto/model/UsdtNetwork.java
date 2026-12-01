package com.botshop.crypto.model;

public enum UsdtNetwork {
    BEP20("BEP20", "CHUYỂN VÍ (BEP20)", "Pay with BEP20"),
    TRC20("TRC20", "CHUYỂN VÍ (TRON / TRC20)", "Pay with TRON(TRX)"),
    BINANCE("BINANCE", "CHUYỂN NỘI BỘ BINANCE PAY", "Pay with Binance");

    private final String code;
    private final String headerLabel;
    private final String buttonLabel;

    UsdtNetwork(String code, String headerLabel, String buttonLabel) {
        this.code = code;
        this.headerLabel = headerLabel;
        this.buttonLabel = buttonLabel;
    }

    public String getCode() {
        return code;
    }

    public String getHeaderLabel() {
        return headerLabel;
    }

    public String getButtonLabel() {
        return buttonLabel;
    }

    public static UsdtNetwork fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(java.util.Locale.ROOT);
        for (UsdtNetwork n : values()) {
            if (n.code.equals(normalized)) {
                return n;
            }
        }
        return null;
    }
}
