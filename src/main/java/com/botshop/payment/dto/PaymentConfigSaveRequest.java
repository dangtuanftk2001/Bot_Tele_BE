package com.botshop.payment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

@Getter
@Setter
public class PaymentConfigSaveRequest {

    @Size(max = 100, message = "Tên ngân hàng tối đa 100 ký tự")
    private String bankName;

    @Size(max = 50, message = "Số tài khoản tối đa 50 ký tự")
    private String accountNumber;

    @Size(max = 100, message = "Chủ tài khoản tối đa 100 ký tự")
    private String accountHolder;

    @Size(max = 50, message = "Mã ngân hàng tối đa 50 ký tự")
    private String bankCode;

    private Boolean isActive;

    /** Bắt và từ chối nếu client cố tình gửi isDefault qua POST create hoặc PUT update */
    @JsonProperty(value = "isDefault", access = JsonProperty.Access.WRITE_ONLY)
    private Boolean requestedIsDefault;

    @Size(max = 50, message = "Webhook provider tối đa 50 ký tự")
    private String webhookProvider;

    @Size(max = 100, message = "Provider bank account ID tối đa 100 ký tự")
    private String providerBankAccId;

    @Min(value = 1, message = "Thời gian giữ chỗ tối thiểu 1 phút")
    @Max(value = 1440, message = "Thời gian giữ chỗ tối đa 1440 phút (24h)")
    private Integer paymentTimeoutMinutes;

    @Size(max = 20, message = "Loại phí tối đa 20 ký tự")
    @Pattern(regexp = "FIXED|PERCENT", message = "Loại phí phải là FIXED hoặc PERCENT")
    private String bankFeeType;

    @PositiveOrZero(message = "Phí ngân hàng không được âm")
    private BigDecimal bankFeeAmount;

    @Min(value = 0, message = "Số đơn chờ thanh toán tối đa không được âm (0 = không giới hạn)")
    @Max(value = 100, message = "Số đơn chờ thanh toán tối đa không vượt quá 100")
    private Integer maxPendingOrdersPerCustomer;

    private String guideContent;

    // Secret fields (Write-only, max 255)
    @Size(max = 255, message = "Webhook API Key tối đa 255 ký tự")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String webhookApiKey;

    @Size(max = 255, message = "Webhook Secret tối đa 255 ký tự")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String webhookSecret;

    // Explicit Clear Flags
    private Boolean clearWebhookApiKey = false;
    private Boolean clearWebhookSecret = false;

    // Admin Sudo Password (Write-only, max 256)
    @Size(max = 256, message = "Mật khẩu không được vượt quá 256 ký tự")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String adminPassword;

    @Override
    public String toString() {
        return "PaymentConfigSaveRequest(bankName=" + bankName + ", accountNumber=***" 
                + ", isActive=" + isActive + ")";
    }
}
