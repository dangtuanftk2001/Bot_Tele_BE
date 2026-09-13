package com.botshop.category.service;

import com.botshop.category.dto.CategoryDto;
import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.exception.ResourceNotFoundException;
import com.botshop.product.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CategoryServiceTest {

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private ProductRepository productRepository;

    @InjectMocks
    private CategoryService categoryService;

    private Category createCategory(Long id, String name, String slug, Boolean isActive) {
        Category cat = new Category();
        cat.setId(id);
        cat.setName(name);
        cat.setSlug(slug);
        cat.setIsActive(isActive);
        cat.setSortOrder(0);
        return cat;
    }

    @Test
    void deleteCategory_whenDefaultCategory_shouldThrowBusinessException() {
        Category defaultCat = createCategory(1L, "Sản phẩm khác", Category.DEFAULT_SLUG, true);
        when(categoryRepository.findById(1L)).thenReturn(Optional.of(defaultCat));

        BusinessException ex = assertThrows(BusinessException.class, () -> categoryService.deleteCategory(1L));
        assertEquals("Không thể xóa danh mục mặc định \"Sản phẩm khác\"!", ex.getMessage());
        verify(categoryRepository, never()).delete(any(Category.class));
        verify(productRepository, never()).bulkUpdateCategory(anyLong(), any(Category.class));
    }

    @Test
    void deleteCategory_whenCategoryHasProducts_shouldBulkMoveProductsAndDelete() {
        Category customCat = createCategory(2L, "Netflix", "netflix", true);
        Category defaultCat = createCategory(1L, "Sản phẩm khác", Category.DEFAULT_SLUG, true);

        when(categoryRepository.findById(2L)).thenReturn(Optional.of(customCat));
        when(categoryRepository.findBySlug(Category.DEFAULT_SLUG)).thenReturn(Optional.of(defaultCat));
        when(productRepository.bulkUpdateCategory(eq(2L), eq(defaultCat))).thenReturn(5);

        assertDoesNotThrow(() -> categoryService.deleteCategory(2L));

        verify(productRepository).bulkUpdateCategory(2L, defaultCat);
        verify(categoryRepository).delete(customCat);
    }

    @Test
    void deleteCategory_whenCategoryNotExists_shouldThrowResourceNotFoundException() {
        when(categoryRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> categoryService.deleteCategory(99L));
        verify(categoryRepository, never()).delete(any(Category.class));
    }

    @Test
    void updateCategory_whenChangingDefaultSlug_shouldThrowBusinessException() {
        Category defaultCat = createCategory(1L, "Sản phẩm khác", Category.DEFAULT_SLUG, true);
        when(categoryRepository.findById(1L)).thenReturn(Optional.of(defaultCat));

        CategoryDto dto = new CategoryDto();
        dto.setName("Sản phẩm khác");
        dto.setSlug("changed-slug");
        dto.setIsActive(true);

        BusinessException ex = assertThrows(BusinessException.class, () -> categoryService.updateCategory(1L, dto));
        assertEquals("Không thể thay đổi mã (slug) của danh mục mặc định", ex.getMessage());
    }

    @Test
    void updateCategory_whenDisablingDefaultCategory_shouldThrowBusinessException() {
        Category defaultCat = createCategory(1L, "Sản phẩm khác", Category.DEFAULT_SLUG, true);
        when(categoryRepository.findById(1L)).thenReturn(Optional.of(defaultCat));

        CategoryDto dto = new CategoryDto();
        dto.setName("Sản phẩm khác");
        dto.setSlug(Category.DEFAULT_SLUG);
        dto.setIsActive(false);

        BusinessException ex = assertThrows(BusinessException.class, () -> categoryService.updateCategory(1L, dto));
        assertEquals("Không thể tắt trạng thái hoạt động của danh mục mặc định", ex.getMessage());
    }

    @Test
    void countProductsByCategory_whenCategoryNotExists_shouldThrowResourceNotFoundException() {
        when(categoryRepository.existsById(99L)).thenReturn(false);

        assertThrows(ResourceNotFoundException.class, () -> categoryService.countProductsByCategory(99L));
        verify(productRepository, never()).countByCategoryId(anyLong());
    }

    @Test
    void countProductsByCategory_whenCategoryExists_shouldReturnCount() {
        when(categoryRepository.existsById(2L)).thenReturn(true);
        when(productRepository.countByCategoryId(2L)).thenReturn(10L);

        long count = categoryService.countProductsByCategory(2L);
        assertEquals(10L, count);
    }

    @Test
    void createCategory_withEmojiId_shouldNormalizeAndSave() {
        CategoryDto dto = new CategoryDto();
        dto.setName("Netflix");
        dto.setSlug("netflix");
        dto.setIconCustomEmojiId("  5368324170671202286  ");

        when(categoryRepository.existsBySlug("netflix")).thenReturn(false);
        when(categoryRepository.save(any(Category.class))).thenAnswer(invocation -> {
            Category saved = invocation.getArgument(0);
            saved.setId(10L);
            return saved;
        });

        CategoryDto result = categoryService.createCategory(dto);

        assertEquals("5368324170671202286", result.getIconCustomEmojiId());
        verify(categoryRepository).save(any(Category.class));
    }

    @Test
    void updateCategory_withBlankEmojiId_shouldNormalizeToNull() {
        Category existing = createCategory(5L, "Game", "game", true);
        existing.setIconCustomEmojiId("5368324170671202286");

        when(categoryRepository.findById(5L)).thenReturn(Optional.of(existing));
        when(categoryRepository.save(any(Category.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CategoryDto updateDto = new CategoryDto();
        updateDto.setName("Game Updated");
        updateDto.setSlug("game");
        updateDto.setIconCustomEmojiId("   ");

        CategoryDto result = categoryService.updateCategory(5L, updateDto);

        org.junit.jupiter.api.Assertions.assertNull(result.getIconCustomEmojiId());
        org.junit.jupiter.api.Assertions.assertNull(existing.getIconCustomEmojiId());
        verify(categoryRepository).save(existing);
    }
}
