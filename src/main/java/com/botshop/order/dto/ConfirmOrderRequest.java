package com.botshop.order.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ConfirmOrderRequest {

    @NotBlank(message = "Vui lòng nhập lý do / mã giao dịch ngân hàng đã đối chiếu")
    @Size(max = 500, message = "Lý do không được vượt quá 500 ký tự")
    private String reason;

    // Unique toàn hệ thống: một biên lai ngân hàng không được dùng duyệt nhiều đơn
    @NotBlank(message = "Vui lòng nhập mã giao dịch ngân hàng đã đối chiếu")
    @Size(max = 100, message = "Mã giao dịch không được vượt quá 100 ký tự")
    private String bankTransactionRef;

    @NotBlank(message = "Vui lòng nhập mật khẩu Admin")
    @Size(max = 256, message = "Mật khẩu không được vượt quá 256 ký tự")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String adminPassword;
}
