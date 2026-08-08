package com.botshop.product.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Getter
@Setter
public class ProductDto {
    private Long id;

    @NotNull
    private Long categoryId;

    @NotBlank
    private String name;

    @NotBlank
    private String slug;

    private String description;

    @NotNull
    private BigDecimal price;

    private String imageUrl;

    private Boolean isActive = true;

    private String deliveryMode = "AUTO";

    private Integer stockCount = 0;

    private LocalDateTime createdAt;
}

