package com.botshop.product.service;

import com.botshop.product.specification.ProductSpecification;
import com.botshop.product.dto.ProductDto;
import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.exception.ResourceNotFoundException;
import com.botshop.product.entity.Product;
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
public class ProductService {

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    public PageResponse<ProductDto> getProducts(String keyword, Long categoryId, int page, int size) {
        Specification<Product> spec = Specification.where(ProductSpecification.searchByKeyword(keyword))
                .and(ProductSpecification.filterByCategory(categoryId));
        
        Pageable pageable = PageRequest.of(page, size);
        Page<Product> productPage = productRepository.findAll(spec, pageable);
        
        PageResponse<ProductDto> response = new PageResponse<>();
        response.setContent(productPage.getContent().stream().map(this::mapToDto).collect(Collectors.toList()));
        response.setPageNumber(productPage.getNumber());
        response.setPageSize(productPage.getSize());
        response.setTotalElements(productPage.getTotalElements());
        response.setTotalPages(productPage.getTotalPages());
        response.setLast(productPage.isLast());
        
        return response;
    }

    public ProductDto getProductById(Long id) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + id));
        return mapToDto(product);
    }

    public ProductDto createProduct(ProductDto productDto) {
        if (productRepository.existsBySlug(productDto.getSlug())) {
            throw new BusinessException("Slug already exists");
        }

        Category category = categoryRepository.findById(productDto.getCategoryId())
                .orElseThrow(() -> new ResourceNotFoundException("Category not found"));

        Product product = mapToEntity(productDto, category);
        product = productRepository.save(product);
        return mapToDto(product);
    }

    public ProductDto updateProduct(Long id, ProductDto productDto) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + id));

        if (!product.getSlug().equals(productDto.getSlug()) && productRepository.existsBySlug(productDto.getSlug())) {
            throw new BusinessException("Slug already exists");
        }

        Category category = categoryRepository.findById(productDto.getCategoryId())
                .orElseThrow(() -> new ResourceNotFoundException("Category not found"));

        product.setCategory(category);
        product.setName(productDto.getName());
        product.setSlug(productDto.getSlug());
        product.setDescription(productDto.getDescription());
        product.setPrice(productDto.getPrice());
        product.setImageUrl(productDto.getImageUrl());
        
        if (productDto.getIsActive() != null) product.setIsActive(productDto.getIsActive());
        if (productDto.getDeliveryMode() != null) product.setDeliveryMode(productDto.getDeliveryMode());
        if (productDto.getAccountFormat() != null) product.setAccountFormat(productDto.getAccountFormat());
        if (productDto.getDisplayType() != null) product.setDisplayType(productDto.getDisplayType());
        if (productDto.getAttributes() != null) product.setAttributes(productDto.getAttributes());

        product = productRepository.save(product);
        return mapToDto(product);
    }

    public void deleteProduct(Long id) {
        if (!productRepository.existsById(id)) {
            throw new ResourceNotFoundException("Product not found");
        }
        productRepository.deleteById(id);
    }

    private ProductDto mapToDto(Product product) {
        ProductDto dto = new ProductDto();
        dto.setId(product.getId());
        dto.setCategoryId(product.getCategory().getId());
        dto.setName(product.getName());
        dto.setSlug(product.getSlug());
        dto.setDescription(product.getDescription());
        dto.setPrice(product.getPrice());
        dto.setImageUrl(product.getImageUrl());
        dto.setIsActive(product.getIsActive());
        dto.setDeliveryMode(product.getDeliveryMode());
        dto.setStockCount(product.getStockCount());
        dto.setAccountFormat(product.getAccountFormat());
        dto.setDisplayType(product.getDisplayType());
        dto.setAttributes(product.getAttributes());
        dto.setCreatedAt(product.getCreatedAt());
        return dto;
    }

    private Product mapToEntity(ProductDto dto, Category category) {
        return Product.builder()
                .category(category)
                .name(dto.getName())
                .slug(dto.getSlug())
                .description(dto.getDescription())
                .price(dto.getPrice())
                .imageUrl(dto.getImageUrl())
                .isActive(dto.getIsActive() != null ? dto.getIsActive() : true)
                .deliveryMode(dto.getDeliveryMode() != null ? dto.getDeliveryMode() : "AUTO")
                .accountFormat(dto.getAccountFormat() != null ? dto.getAccountFormat() : "Tài khoản|Mật khẩu")
                .displayType(dto.getDisplayType() != null ? dto.getDisplayType() : "MULTI_LINE")
                .attributes(dto.getAttributes() != null ? dto.getAttributes() : new java.util.HashMap<>())
                .stockCount(0) // Mặc định = 0, update khi nhập Account
                .build();
    }
}


