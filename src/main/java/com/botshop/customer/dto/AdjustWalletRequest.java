package com.botshop.customer.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class AdjustWalletRequest {

    @NotBlank(message = "Hành động không được để trống (DEPOSIT hoặc REFUND)")
    private String action; // "DEPOSIT" (Cộng ví) hoặc "REFUND" (Trừ ví / Hoàn tiền)

    @NotNull(message = "Số tiền không được để trống")
    @DecimalMin(value = "1000", message = "Số tiền điều chỉnh tối thiểu là 1.000đ")
    private BigDecimal amount;

    @NotBlank(message = "Lý do điều chỉnh không được để trống")
    private String reason;

    @NotBlank(message = "Mã chống trùng requestId không được để trống")
    // Lưu thành "ADMIN_ADJUST:" + requestId vào cột VARCHAR(100)
    @Size(max = 87, message = "requestId không được vượt quá 87 ký tự")
    private String requestId;

    @NotBlank(message = "Vui lòng nhập mật khẩu xác nhận của bạn để thực hiện thao tác này")
    private String adminPassword;
}
