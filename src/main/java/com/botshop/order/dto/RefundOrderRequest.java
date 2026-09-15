package com.botshop.order.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RefundOrderRequest {

    @Size(max = 500, message = "Lý do không được vượt quá 500 ký tự")
    private String reason;

    @NotBlank(message = "Vui lòng nhập mật khẩu Admin")
    @Size(max = 256, message = "Mật khẩu không được vượt quá 256 ký tự")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String adminPassword;
}
