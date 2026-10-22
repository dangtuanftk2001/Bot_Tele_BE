package com.botshop.payment.qr;

import java.math.BigDecimal;

public interface PaymentQrImageProvider {
    QrImage generate(String bankId, String accountNumber, String accountName,
            BigDecimal amount, String transferContent);
}
