package com.botshop.payment.dto;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class SepayWebhookRequest {
    private Long id;
    private String gateway;
    private String transactionDate;
    private String accountNumber;
    private String subAccount;
    private String transferType;
    private BigDecimal transferAmount;
    private BigDecimal accumulated;
    private String code;
    private String content;
    private String referenceCode;
    private String description;
}
