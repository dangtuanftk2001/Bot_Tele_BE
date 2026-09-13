package com.botshop.category.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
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
    
    @Pattern(regexp = "^[0-9]{1,32}$|^$", message = "Icon Custom Emoji ID chỉ được chứa các chữ số")
    private String iconCustomEmojiId;
    
    private Boolean isActive = true;
    
    private Integer sortOrder = 0;
    
    private LocalDateTime createdAt;
}

