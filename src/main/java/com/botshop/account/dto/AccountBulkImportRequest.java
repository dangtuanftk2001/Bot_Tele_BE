package com.botshop.account.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.List;

@Getter
@Setter
public class AccountBulkImportRequest {
    @NotNull
    private Long productId;
    
    @NotEmpty
    private List<List<String>> accountDataList;

    /** Giá vốn / tài khoản cho đợt nhập này (VNĐ). Để trống = lấy theo giá vốn mặc định của sản phẩm. */
    @PositiveOrZero(message = "Giá vốn không được là số âm")
    private BigDecimal costPrice;

    private Boolean notifyCustomers = false;

    private String customMessage;
}

