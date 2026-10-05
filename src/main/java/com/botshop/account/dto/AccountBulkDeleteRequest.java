package com.botshop.account.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class AccountBulkDeleteRequest {

    @NotEmpty(message = "Phải chọn ít nhất một account")
    @Size(max = 500, message = "Chỉ được xóa tối đa 500 account mỗi lần")
    private List<@NotNull(message = "ID account không được để trống") @Positive(message = "ID account phải lớn hơn 0") Long> accountIds;
}
