package com.fooddelivery.menu.controller;

import com.fooddelivery.menu.config.OpenApiConfig;
import com.fooddelivery.menu.dto.request.CreateMenuRequest;
import com.fooddelivery.menu.dto.request.UpdateMenuRequest;
import com.fooddelivery.menu.dto.response.MenuDetailsResponse;
import com.fooddelivery.menu.dto.response.MenuResponse;
import com.fooddelivery.menu.service.MenuService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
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
@Tag(name = "Menus", description = "Restaurant menu management and retrieval APIs")
public class MenuController {

    private final MenuService menuService;

    @PostMapping("/restaurants/{restaurantId}/menus")
    @PreAuthorize("hasAnyRole('RESTAURANT_OWNER', 'ADMIN')")
    @Operation(summary = "Create a menu for a restaurant", security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME))
    public ResponseEntity<MenuResponse> createMenu(
            @PathVariable UUID restaurantId,
            @Valid @RequestBody CreateMenuRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(menuService.createMenu(restaurantId, request));
    }

    @GetMapping("/restaurants/{restaurantId}/menus")
    @Operation(summary = "List menus for a restaurant (published for customers, all for owner/admin)")
    public ResponseEntity<List<MenuResponse>> listMenus(@PathVariable UUID restaurantId) {
        return ResponseEntity.ok(menuService.listMenus(restaurantId));
    }

    @GetMapping("/menus/{menuId}")
    @Operation(summary = "Get menu details with categories and items")
    public ResponseEntity<MenuDetailsResponse> getMenuDetails(@PathVariable UUID menuId) {
        return ResponseEntity.ok(menuService.getMenuDetails(menuId));
    }

    @PutMapping("/menus/{menuId}")
    @PreAuthorize("hasAnyRole('RESTAURANT_OWNER', 'ADMIN')")
    @Operation(summary = "Update menu name, description, or status", security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME))
    public ResponseEntity<MenuResponse> updateMenu(
            @PathVariable UUID menuId,
            @Valid @RequestBody UpdateMenuRequest request) {
        return ResponseEntity.ok(menuService.updateMenu(menuId, request));
    }
}
