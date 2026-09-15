package com.botshop.payment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class LinkOrderFromEventRequest {

    @NotBlank(message = "Mã đơn hàng không được để trống")
    @Size(max = 100, message = "Mã đơn hàng không hợp lệ")
    private String orderCode;

    @Size(max = 500, message = "Ghi chú không được vượt quá 500 ký tự")
    private String note;

    @NotBlank(message = "Vui lòng nhập mật khẩu Admin")
    @Size(max = 256, message = "Mật khẩu không được vượt quá 256 ký tự")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String adminPassword;
}
