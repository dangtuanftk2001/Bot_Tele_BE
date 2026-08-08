package com.botshop.category.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

@Getter
@Setter
public class CategoryDto {
    private Long id;
    
    @NotBlank
    private String name;
    
    @NotBlank
    private String slug;
    
    private String description;
    
    private String imageUrl;
    
    private Boolean isActive = true;
    
    private Integer sortOrder = 0;
    
    private LocalDateTime createdAt;
}

