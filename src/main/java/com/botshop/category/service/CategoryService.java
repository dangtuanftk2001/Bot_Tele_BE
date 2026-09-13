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
        
        boolean isDefaultCategory = Category.DEFAULT_SLUG.equals(category.getSlug());

        if (isDefaultCategory && !Category.DEFAULT_SLUG.equals(categoryDto.getSlug())) {
            throw new BusinessException("Không thể thay đổi mã (slug) của danh mục mặc định");
        }

        if (isDefaultCategory && Boolean.FALSE.equals(categoryDto.getIsActive())) {
            throw new BusinessException("Không thể tắt trạng thái hoạt động của danh mục mặc định");
        }

        if (!category.getSlug().equals(categoryDto.getSlug()) && categoryRepository.existsBySlug(categoryDto.getSlug())) {
            throw new BusinessException("Slug already exists");
        }

        category.setName(categoryDto.getName());
        category.setSlug(categoryDto.getSlug());
        category.setDescription(categoryDto.getDescription());
        category.setImageUrl(categoryDto.getImageUrl());
        category.setIconCustomEmojiId(normalizeEmojiId(categoryDto.getIconCustomEmojiId()));
        if (categoryDto.getIsActive() != null) category.setIsActive(categoryDto.getIsActive());
        if (categoryDto.getSortOrder() != null) category.setSortOrder(categoryDto.getSortOrder());

        category = categoryRepository.save(category);
        return mapToDto(category);
    }

    @org.springframework.transaction.annotation.Transactional
    public void deleteCategory(Long id) {
        Category category = categoryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Category not found with id: " + id));

        if (Category.DEFAULT_SLUG.equals(category.getSlug())) {
            throw new BusinessException("Không thể xóa danh mục mặc định \"Sản phẩm khác\"!");
        }

        Category defaultCategory = categoryRepository.findBySlug(Category.DEFAULT_SLUG)
                .orElseThrow(() -> new BusinessException("Danh mục mặc định chưa được khởi tạo trong hệ thống!"));

        // Chuyển toàn bộ sản phẩm thuộc danh mục này sang danh mục mặc định
        productRepository.bulkUpdateCategory(id, defaultCategory);

        categoryRepository.delete(category);
    }

    public long countProductsByCategory(Long categoryId) {
        if (!categoryRepository.existsById(categoryId)) {
            throw new ResourceNotFoundException("Category not found with id: " + categoryId);
        }
        return productRepository.countByCategoryId(categoryId);
    }

    private String normalizeEmojiId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        return id.trim();
    }

    private CategoryDto mapToDto(Category category) {
        CategoryDto dto = new CategoryDto();
        dto.setId(category.getId());
        dto.setName(category.getName());
        dto.setSlug(category.getSlug());
        dto.setDescription(category.getDescription());
        dto.setImageUrl(category.getImageUrl());
        dto.setIconCustomEmojiId(category.getIconCustomEmojiId());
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
                .iconCustomEmojiId(normalizeEmojiId(dto.getIconCustomEmojiId()))
                .isActive(dto.getIsActive() != null ? dto.getIsActive() : true)
                .sortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0)
                .build();
    }
}


