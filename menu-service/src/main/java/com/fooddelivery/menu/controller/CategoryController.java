package com.fooddelivery.menu.controller;

import com.fooddelivery.menu.config.OpenApiConfig;
import com.fooddelivery.menu.dto.request.CreateCategoryRequest;
import com.fooddelivery.menu.dto.request.UpdateCategoryRequest;
import com.fooddelivery.menu.dto.response.CategoryResponse;
import com.fooddelivery.menu.service.CategoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
@Tag(name = "Categories", description = "Menu category management and retrieval APIs")
public class CategoryController {

    private final CategoryService categoryService;

    @PostMapping("/menus/{menuId}/categories")
    @PreAuthorize("hasAnyRole('RESTAURANT_OWNER', 'ADMIN')")
    @Operation(summary = "Create a category within a menu", security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME))
    public ResponseEntity<CategoryResponse> createCategory(
            @PathVariable UUID menuId,
            @Valid @RequestBody CreateCategoryRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(categoryService.createCategory(menuId, request));
    }

    @GetMapping("/menus/{menuId}/categories")
    @Operation(summary = "List categories in display order")
    public ResponseEntity<List<CategoryResponse>> listCategories(@PathVariable UUID menuId) {
        return ResponseEntity.ok(categoryService.listCategories(menuId));
    }

    @PutMapping("/categories/{categoryId}")
    @PreAuthorize("hasAnyRole('RESTAURANT_OWNER', 'ADMIN')")
    @Operation(summary = "Update a category", security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME))
    public ResponseEntity<CategoryResponse> updateCategory(
            @PathVariable UUID categoryId,
            @Valid @RequestBody UpdateCategoryRequest request) {
        return ResponseEntity.ok(categoryService.updateCategory(categoryId, request));
    }

    @DeleteMapping("/categories/{categoryId}")
    @PreAuthorize("hasAnyRole('RESTAURANT_OWNER', 'ADMIN')")
    @Operation(summary = "Deactivate (soft delete) a category", security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME))
    public ResponseEntity<Void> deactivateCategory(@PathVariable UUID categoryId) {
        categoryService.deactivateCategory(categoryId);
        return ResponseEntity.noContent().build();
    }
}
