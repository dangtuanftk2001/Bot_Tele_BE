package com.botshop.category.repository;

import com.botshop.category.entity.Category;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface CategoryRepository extends JpaRepository<Category, Long>, JpaSpecificationExecutor<Category> {
    Optional<Category> findBySlug(String slug);
    boolean existsBySlug(String slug);
    java.util.List<Category> findByIsActiveTrueOrderBySortOrderAsc();
}
