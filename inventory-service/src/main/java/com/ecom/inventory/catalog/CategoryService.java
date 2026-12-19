package com.ecom.inventory.catalog;

import java.util.List;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.inventory.catalog.CatalogDtos.CategoryResponse;
import com.ecom.inventory.catalog.CatalogDtos.CreateCategoryRequest;
import com.ecom.inventory.catalog.CatalogDtos.UpdateCategoryRequest;

@Service
@Transactional(readOnly = true)
public class CategoryService {

    private final CategoryRepository categories;
    private final ProductRepository products;

    public CategoryService(CategoryRepository categories, ProductRepository products) {
        this.categories = categories;
        this.products = products;
    }

    public List<CategoryResponse> list() {
        return categories.findAll(Sort.by("code")).stream().map(CategoryResponse::from).toList();
    }

    public CategoryResponse get(String code) {
        return CategoryResponse.from(find(code));
    }

    @Transactional
    public CategoryResponse create(CreateCategoryRequest request) {
        if (categories.existsByCode(request.code())) {
            throw new ConflictException("CATEGORY_ALREADY_EXISTS", "Category " + request.code() + " already exists.");
        }
        return CategoryResponse.from(categories.save(
                new Category(request.code(), request.name(), request.description())));
    }

    @Transactional
    public CategoryResponse update(String code, UpdateCategoryRequest request) {
        Category category = find(code);
        category.update(request.name(), request.description());
        return CategoryResponse.from(category);
    }

    /** Only empty categories can be deleted; products (even inactive ones) keep their category for history. */
    @Transactional
    public void delete(String code) {
        Category category = find(code);
        if (products.existsByCategory(category)) {
            throw new ConflictException("CATEGORY_IN_USE", "Category " + code + " still has products.");
        }
        categories.delete(category);
    }

    Category find(String code) {
        return categories.findByCode(code)
                .orElseThrow(() -> new NotFoundException("CATEGORY_NOT_FOUND", "Category " + code + " not found."));
    }
}
