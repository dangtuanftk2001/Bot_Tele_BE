package com.botshop.payment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class StepUpPasswordRequest {

    @NotBlank(message = "Vui lòng nhập mật khẩu xác nhận của Admin")
    @Size(max = 256, message = "Mật khẩu không được vượt quá 256 ký tự")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String adminPassword;
}
