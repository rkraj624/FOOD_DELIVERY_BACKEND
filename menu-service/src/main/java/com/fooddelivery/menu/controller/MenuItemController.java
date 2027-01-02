package com.fooddelivery.menu.controller;

import com.fooddelivery.menu.config.OpenApiConfig;
import com.fooddelivery.menu.dto.request.CreateMenuItemRequest;
import com.fooddelivery.menu.dto.request.UpdateAvailabilityRequest;
import com.fooddelivery.menu.dto.request.UpdateMenuItemRequest;
import com.fooddelivery.menu.dto.response.MenuItemResponse;
import com.fooddelivery.menu.service.MenuItemService;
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
import org.springframework.web.bind.annotation.PatchMapping;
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
@Tag(name = "Menu Items", description = "Menu item management, pricing, and availability APIs")
public class MenuItemController {

    private final MenuItemService menuItemService;

    @PostMapping("/categories/{categoryId}/items")
    @PreAuthorize("hasAnyRole('RESTAURANT_OWNER', 'ADMIN')")
    @Operation(summary = "Create a menu item inside a category", security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME))
    public ResponseEntity<MenuItemResponse> createItem(
            @PathVariable UUID categoryId,
            @Valid @RequestBody CreateMenuItemRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(menuItemService.createItem(categoryId, request));
    }

    @GetMapping("/categories/{categoryId}/items")
    @Operation(summary = "List menu items inside a category")
    public ResponseEntity<List<MenuItemResponse>> listItems(@PathVariable UUID categoryId) {
        return ResponseEntity.ok(menuItemService.listItemsByCategory(categoryId));
    }

    @GetMapping("/items/{itemId}")
    @Operation(summary = "Get menu item details")
    public ResponseEntity<MenuItemResponse> getItem(@PathVariable UUID itemId) {
        return ResponseEntity.ok(menuItemService.getItem(itemId));
    }

    @PutMapping("/items/{itemId}")
    @PreAuthorize("hasAnyRole('RESTAURANT_OWNER', 'ADMIN')")
    @Operation(summary = "Update menu item details and price", security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME))
    public ResponseEntity<MenuItemResponse> updateItem(
            @PathVariable UUID itemId,
            @Valid @RequestBody UpdateMenuItemRequest request) {
        return ResponseEntity.ok(menuItemService.updateItem(itemId, request));
    }

    @PatchMapping("/items/{itemId}/availability")
    @PreAuthorize("hasAnyRole('RESTAURANT_OWNER', 'ADMIN')")
    @Operation(summary = "Toggle menu item availability", security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME))
    public ResponseEntity<MenuItemResponse> updateAvailability(
            @PathVariable UUID itemId,
            @Valid @RequestBody UpdateAvailabilityRequest request) {
        return ResponseEntity.ok(menuItemService.updateAvailability(itemId, request));
    }

    @DeleteMapping("/items/{itemId}")
    @PreAuthorize("hasAnyRole('RESTAURANT_OWNER', 'ADMIN')")
    @Operation(summary = "Deactivate (archive) a menu item", security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME))
    public ResponseEntity<Void> deactivateItem(@PathVariable UUID itemId) {
        menuItemService.deactivateItem(itemId);
        return ResponseEntity.noContent().build();
    }
}
