package cart.service.service;

import cart.service.cache.CartCacheService;
import cart.service.client.MenuServiceClient;
import cart.service.client.dto.MenuItemSnapshot;
import cart.service.config.AppProperties;
import cart.service.dto.request.AddCartItemRequest;
import cart.service.dto.response.CartResponse;
import cart.service.dto.response.CartValidationResponse;
import cart.service.entity.Cart;
import cart.service.entity.CartItem;
import cart.service.enums.CartStatus;
import cart.service.exception.BusinessException;
import cart.service.exception.ConflictException;
import cart.service.exception.ForbiddenOperationException;
import cart.service.repository.CartItemRepository;
import cart.service.repository.CartRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CartServiceTest {

    @Mock
    private CartRepository cartRepository;
    @Mock
    private CartItemRepository cartItemRepository;
    @Mock
    private MenuServiceClient menuServiceClient;
    @Mock
    private CartCacheService cacheService;

    private CartService cartService;
    private UUID userId;
    private UUID restaurantId;
    private UUID cartId;
    private UUID menuItemId;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties();
        props.getCart().setMaxItemQuantity(10);
        cartService = new CartService(cartRepository, cartItemRepository, menuServiceClient,
                new CartPricingService(), cacheService, props);
        userId = UUID.randomUUID();
        restaurantId = UUID.randomUUID();
        cartId = UUID.randomUUID();
        menuItemId = UUID.randomUUID();
    }

    @Test
    void addsNewItemUsingMenuServicePrice() {
        Cart cart = activeCart(userId, restaurantId);
        when(menuServiceClient.lookupItems(List.of(menuItemId))).thenReturn(Map.of(
                menuItemId, new MenuItemSnapshot(menuItemId, restaurantId, "Paneer Wrap",
                        new BigDecimal("180.00"), true, true)));
        when(cartRepository.findById(cartId)).thenReturn(Optional.of(cart));
        when(cartItemRepository.findByCart_IdAndMenuItemId(cartId, menuItemId)).thenReturn(Optional.empty());
        when(cartRepository.saveAndFlush(any(Cart.class))).thenAnswer(inv -> inv.getArgument(0));

        CartResponse response = cartService.addItem(userId, cartId, new AddCartItemRequest(menuItemId, 2));

        assertEquals(new BigDecimal("360.00"), response.subtotal());
        assertEquals(2, response.itemCount());
        assertEquals("Paneer Wrap", response.items().getFirst().itemName());
    }

    @Test
    void rejectsItemFromDifferentRestaurant() {
        Cart cart = activeCart(userId, restaurantId);
        when(menuServiceClient.lookupItems(List.of(menuItemId))).thenReturn(Map.of(
                menuItemId, new MenuItemSnapshot(menuItemId, UUID.randomUUID(), "Burger",
                        new BigDecimal("120.00"), true, true)));
        when(cartRepository.findById(cartId)).thenReturn(Optional.of(cart));

        assertThrows(ConflictException.class,
                () -> cartService.addItem(userId, cartId, new AddCartItemRequest(menuItemId, 1)));
    }

    @Test
    void rejectsUnavailableMenuItem() {
        when(menuServiceClient.lookupItems(List.of(menuItemId))).thenReturn(Map.of(
                menuItemId, new MenuItemSnapshot(menuItemId, restaurantId, "Wrap",
                        new BigDecimal("180.00"), false, true)));

        assertThrows(ConflictException.class,
                () -> cartService.addItem(userId, cartId, new AddCartItemRequest(menuItemId, 1)));
    }

    @Test
    void rejectsOtherUsersCart() {
        Cart otherUsersCart = activeCart(UUID.randomUUID(), restaurantId);
        when(cacheService.get(userId, cartId)).thenReturn(Optional.empty());
        when(cartRepository.findById(cartId)).thenReturn(Optional.of(otherUsersCart));

        assertThrows(ForbiddenOperationException.class, () -> cartService.getCart(userId, cartId));
    }

    @Test
    void rejectsQuantityOverLimit() {
        assertThrows(BusinessException.class,
                () -> cartService.addItem(userId, cartId, new AddCartItemRequest(menuItemId, 11)));
    }

    @Test
    void detectsPriceChangeDuringValidation() {
        Cart cart = activeCart(userId, restaurantId);
        cart.addItem(CartItem.builder()
                .id(UUID.randomUUID())
                .menuItemId(menuItemId)
                .itemName("Wrap")
                .unitPrice(new BigDecimal("180.00"))
                .quantity(2)
                .build());
        when(cartRepository.findById(cartId)).thenReturn(Optional.of(cart));
        when(menuServiceClient.lookupItems(List.of(menuItemId))).thenReturn(Map.of(
                menuItemId, new MenuItemSnapshot(menuItemId, restaurantId, "Wrap",
                        new BigDecimal("200.00"), true, true)));

        CartValidationResponse result = cartService.validateCart(userId, cartId);

        assertFalse(result.valid());
        assertEquals(1, result.priceChangedItems().size());
        assertEquals(new BigDecimal("400.00"), result.subtotal());
        assertTrue(result.unavailableItems().isEmpty());
    }

    private Cart activeCart(UUID owner, UUID restId) {
        return Cart.builder()
                .id(cartId)
                .userId(owner)
                .restaurantId(restId)
                .status(CartStatus.ACTIVE)
                .build();
    }
}
