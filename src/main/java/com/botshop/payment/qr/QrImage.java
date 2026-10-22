package com.botshop.payment.qr;

public record QrImage(byte[] content, String fileName) {
    public QrImage {
        content = content.clone();
    }

    @Override
    public byte[] content() {
        return content.clone();
    }
}
