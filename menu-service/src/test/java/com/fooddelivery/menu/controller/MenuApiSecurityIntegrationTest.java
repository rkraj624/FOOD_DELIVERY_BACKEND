package com.fooddelivery.menu.controller;

import com.fooddelivery.menu.client.RestaurantVerificationClient;
import com.fooddelivery.menu.client.dto.RestaurantOwnershipResponse;
import com.fooddelivery.menu.repository.MenuCategoryRepository;
import com.fooddelivery.menu.repository.MenuItemRepository;
import com.fooddelivery.menu.repository.MenuRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MenuApiSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private MenuRepository menuRepository;
    @Autowired
    private MenuCategoryRepository categoryRepository;
    @Autowired
    private MenuItemRepository itemRepository;

    @MockitoBean
    private RestaurantVerificationClient restaurantVerificationClient;

    private UUID restaurantId;
    private UUID ownerId;
    private UUID otherOwnerId;

    @BeforeEach
    void setUp() {
        itemRepository.deleteAll();
        categoryRepository.deleteAll();
        menuRepository.deleteAll();

        restaurantId = UUID.randomUUID();
        ownerId = UUID.randomUUID();
        otherOwnerId = UUID.randomUUID();

        when(restaurantVerificationClient.getRestaurantOwnership(restaurantId))
                .thenReturn(new RestaurantOwnershipResponse(restaurantId, ownerId, true));
    }

    @Test
    void unauthenticatedWriteReturns401() throws Exception {
        mockMvc.perform(post("/v1/restaurants/{id}/menus", restaurantId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Main Menu","description":"All day"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void customerCannotCreateMenuReturns403() throws Exception {
        mockMvc.perform(post("/v1/restaurants/{id}/menus", restaurantId)
                        .with(jwt()
                                .jwt(j -> j
                                        .claim("userId", UUID.randomUUID().toString())
                                        .claim("email", "customer@example.com")
                                        .claim("roles", List.of("CUSTOMER")))
                                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Main Menu","description":"All day"}
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    void otherRestaurantOwnerCannotModifyMenuReturns403() throws Exception {
        mockMvc.perform(post("/v1/restaurants/{id}/menus", restaurantId)
                        .with(jwt()
                                .jwt(j -> j
                                        .claim("userId", otherOwnerId.toString())
                                        .claim("email", "other@example.com")
                                        .claim("roles", List.of("RESTAURANT_OWNER")))
                                .authorities(new SimpleGrantedAuthority("ROLE_RESTAURANT_OWNER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Hijack Menu"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
    }

    @Test
    void ownerIdentifiedBySubjectFallbackCanCreateMenu() throws Exception {
        mockMvc.perform(post("/v1/restaurants/{id}/menus", restaurantId)
                        .with(jwt()
                                .jwt(j -> j
                                        .subject(ownerId.toString())
                                        .claim("roles", List.of("RESTAURANT_OWNER")))
                                .authorities(new SimpleGrantedAuthority("ROLE_RESTAURANT_OWNER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Subject Fallback Menu"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Subject Fallback Menu"));
    }

    @Test
    void validationFailureReturns400WithFieldErrors() throws Exception {
        mockMvc.perform(post("/v1/restaurants/{id}/menus", restaurantId)
                        .with(ownerJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"   "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors.name").exists());
    }

    @Test
    void fullOwnerLifecycleAndPublicVisibilityWorkCorrectly() throws Exception {
        // 1. Create menu (DRAFT)
        MvcResult createMenuResult = mockMvc.perform(post("/v1/restaurants/{id}/menus", restaurantId)
                        .with(ownerJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Main Menu","description":"Fresh daily"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn();
        UUID menuId = extractId(createMenuResult);

        // Draft menu is hidden from public
        mockMvc.perform(get("/v1/menus/{menuId}", menuId))
                .andExpect(status().isNotFound());

        // Publish menu
        mockMvc.perform(put("/v1/menus/{menuId}", menuId)
                        .with(ownerJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Main Menu","description":"Fresh daily","status":"PUBLISHED"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        // Second menu cannot also be published (409)
        UUID secondMenuId = extractId(mockMvc.perform(post("/v1/restaurants/{id}/menus", restaurantId)
                        .with(ownerJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Weekend Menu"}
                                """))
                .andExpect(status().isCreated())
                .andReturn());

        mockMvc.perform(put("/v1/menus/{menuId}", secondMenuId)
                        .with(ownerJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Weekend Menu","status":"PUBLISHED"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MENU_ALREADY_PUBLISHED"));

        // Create category + verify duplicate rejected (409)
        UUID categoryId = extractId(mockMvc.perform(post("/v1/menus/{menuId}/categories", menuId)
                        .with(ownerJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Starters","description":"Light bites","displayOrder":1}
                                """))
                .andExpect(status().isCreated())
                .andReturn());

        mockMvc.perform(post("/v1/menus/{menuId}/categories", menuId)
                        .with(ownerJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"  starters ","displayOrder":2}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_CATEGORY"));

        // Create item
        UUID itemId = extractId(mockMvc.perform(post("/v1/categories/{categoryId}/items", categoryId)
                        .with(ownerJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name":"Crispy Corn",
                                  "description":"Sweet corn tossed in spices",
                                  "price":199.00,
                                  "imageUrl":"https://cdn.example.com/corn.jpg",
                                  "isVegetarian":true,
                                  "isAvailable":true,
                                  "displayOrder":1
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.restaurantId").value(restaurantId.toString()))
                .andReturn());

        // Toggle availability to false (still visible publicly with isAvailable=false)
        mockMvc.perform(patch("/v1/items/{itemId}/availability", itemId)
                        .with(ownerJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"available":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isAvailable").value(false));

        // Public menu read shows published menu + active category + item with isAvailable=false
        mockMvc.perform(get("/v1/menus/{menuId}", menuId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories[0].items[0].id").value(itemId.toString()))
                .andExpect(jsonPath("$.categories[0].items[0].isAvailable").value(false));

        // Soft delete item -> 204 and hidden from public
        mockMvc.perform(delete("/v1/items/{itemId}", itemId)
                        .with(ownerJwt()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/v1/items/{itemId}", itemId))
                .andExpect(status().isNotFound());

        // Admin can still view archived item
        mockMvc.perform(get("/v1/items/{itemId}", itemId)
                        .with(adminJwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
    }

    @Test
    void adminCanManageMenuWithoutBeingOwner() throws Exception {
        mockMvc.perform(post("/v1/restaurants/{id}/menus", restaurantId)
                        .with(adminJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Admin Created Menu"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Admin Created Menu"));
    }

    @Test
    void unknownMenuReturns404() throws Exception {
        mockMvc.perform(get("/v1/menus/{menuId}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void swaggerDocsEndpointIsAccessible() throws Exception {
        MvcResult result = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).contains("MenuService API");
    }

    private org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor ownerJwt() {
        return jwt()
                .jwt(j -> j
                        .claim("userId", ownerId.toString())
                        .subject(ownerId.toString())
                        .claim("email", "owner@example.com")
                        .claim("roles", List.of("RESTAURANT_OWNER")))
                .authorities(new SimpleGrantedAuthority("ROLE_RESTAURANT_OWNER"));
    }

    private org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor adminJwt() {
        UUID adminId = UUID.randomUUID();
        return jwt()
                .jwt(j -> j
                        .claim("userId", adminId.toString())
                        .subject(adminId.toString())
                        .claim("email", "admin@example.com")
                        .claim("roles", List.of("ADMIN")))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private UUID extractId(MvcResult result) throws Exception {
        JsonNode node = objectMapper.readTree(result.getResponse().getContentAsString());
        return UUID.fromString(node.get("id").asString());
    }
}
