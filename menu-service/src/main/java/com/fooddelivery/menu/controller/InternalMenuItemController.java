package com.fooddelivery.menu.controller;

import com.fooddelivery.menu.dto.request.MenuItemLookupRequest;
import com.fooddelivery.menu.dto.response.MenuItemLookupResponse;
import com.fooddelivery.menu.service.MenuItemService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Internal bulk item lookup API used by cart-service and order-microservice.
 * Blocked externally at the API Gateway.
 */
@Hidden
@RestController
@RequestMapping("/internal/items")
@RequiredArgsConstructor
public class InternalMenuItemController {

    private final MenuItemService menuItemService;

    @PostMapping("/lookup")
    public ResponseEntity<List<MenuItemLookupResponse>> lookupItems(
            @Valid @RequestBody MenuItemLookupRequest request) {
        return ResponseEntity.ok(menuItemService.lookupItems(request.itemIds()));
    }
}
