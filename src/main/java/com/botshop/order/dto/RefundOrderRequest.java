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

    /**
     * Admin xác nhận chấp nhận rủi ro khi đơn bị đánh dấu deliveryUncertain: Telegram CÓ THỂ đã giao
     * credential và hệ thống không có cách nào thu hồi nó. Quarantine chỉ chặn bán lại cho khách khác.
     * Đây là quyết định shop chịu thất thoát, không phải một thao tác an toàn.
     */
    private boolean acceptPotentialCredentialLoss;
}
