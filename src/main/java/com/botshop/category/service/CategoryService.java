package com.botshop.category.service;

import com.botshop.category.specification.CategorySpecification;
import com.botshop.category.dto.CategoryDto;
import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.exception.ResourceNotFoundException;
import com.botshop.product.repository.ProductRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import com.botshop.common.dto.PageResponse;

import java.util.stream.Collectors;

@Service
public class CategoryService {

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ProductRepository productRepository;

    public PageResponse<CategoryDto> getCategories(String keyword, int page, int size) {
        Specification<Category> spec = Specification.where(CategorySpecification.searchByKeyword(keyword));
        
        Pageable pageable = PageRequest.of(page, size);
        Page<Category> categoryPage = categoryRepository.findAll(spec, pageable);
        
        PageResponse<CategoryDto> response = new PageResponse<>();
        response.setContent(categoryPage.getContent().stream().map(this::mapToDto).collect(Collectors.toList()));
        response.setPageNumber(categoryPage.getNumber());
        response.setPageSize(categoryPage.getSize());
        response.setTotalElements(categoryPage.getTotalElements());
        response.setTotalPages(categoryPage.getTotalPages());
        response.setLast(categoryPage.isLast());
        
        return response;
    }

    public CategoryDto getCategoryById(Long id) {
        Category category = categoryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Category not found with id: " + id));
        return mapToDto(category);
    }

    public CategoryDto createCategory(CategoryDto categoryDto) {
        if (categoryRepository.existsBySlug(categoryDto.getSlug())) {
            throw new BusinessException("Slug already exists");
        }
        Category category = mapToEntity(categoryDto);
        category = categoryRepository.save(category);
        return mapToDto(category);
    }

    public CategoryDto updateCategory(Long id, CategoryDto categoryDto) {
        Category category = categoryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Category not found with id: " + id));
        
        if (!category.getSlug().equals(categoryDto.getSlug()) && categoryRepository.existsBySlug(categoryDto.getSlug())) {
            throw new BusinessException("Slug already exists");
        }

        category.setName(categoryDto.getName());
        category.setSlug(categoryDto.getSlug());
        category.setDescription(categoryDto.getDescription());
        category.setImageUrl(categoryDto.getImageUrl());
        if (categoryDto.getIsActive() != null) category.setIsActive(categoryDto.getIsActive());
        if (categoryDto.getSortOrder() != null) category.setSortOrder(categoryDto.getSortOrder());

        category = categoryRepository.save(category);
        return mapToDto(category);
    }

    public void deleteCategory(Long id) {
        if (!categoryRepository.existsById(id)) {
            throw new ResourceNotFoundException("Category not found with id: " + id);
        }
        if (productRepository.existsByCategoryId(id)) {
            throw new BusinessException("Không thể xóa danh mục này vì đang có sản phẩm thuộc danh mục. Vui lòng chuyển hoặc xóa sản phẩm trước!");
        }
        categoryRepository.deleteById(id);
    }

    private CategoryDto mapToDto(Category category) {
        CategoryDto dto = new CategoryDto();
        dto.setId(category.getId());
        dto.setName(category.getName());
        dto.setSlug(category.getSlug());
        dto.setDescription(category.getDescription());
        dto.setImageUrl(category.getImageUrl());
        dto.setIsActive(category.getIsActive());
        dto.setSortOrder(category.getSortOrder());
        dto.setCreatedAt(category.getCreatedAt());
        return dto;
    }

    private Category mapToEntity(CategoryDto dto) {
        return Category.builder()
                .name(dto.getName())
                .slug(dto.getSlug())
                .description(dto.getDescription())
                .imageUrl(dto.getImageUrl())
                .isActive(dto.getIsActive() != null ? dto.getIsActive() : true)
                .sortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0)
                .build();
    }
}


