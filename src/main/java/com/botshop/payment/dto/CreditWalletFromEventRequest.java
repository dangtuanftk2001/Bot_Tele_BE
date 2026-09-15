package com.botshop.payment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreditWalletFromEventRequest {

    @NotNull(message = "Telegram ID không được để trống")
    @Positive(message = "Telegram ID không hợp lệ")
    private Long telegramId;

    @Size(max = 500, message = "Ghi chú không được vượt quá 500 ký tự")
    private String note;

    @NotBlank(message = "Vui lòng nhập mật khẩu Admin")
    @Size(max = 256, message = "Mật khẩu không được vượt quá 256 ký tự")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String adminPassword;
}
