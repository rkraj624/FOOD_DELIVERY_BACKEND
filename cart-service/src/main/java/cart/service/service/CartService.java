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
import cart.service.exception.ResourceNotFoundException;
import cart.service.repository.CartItemRepository;
import cart.service.repository.CartRepository;
import jakarta.persistence.LockModeType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class CartService {

    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final MenuServiceClient menuServiceClient;
    private final CartPricingService pricingService;
    private final CartCacheService cacheService;
    private final AppProperties appProperties;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate readOnlyTransactionTemplate;

    public CartService(CartRepository cartRepository,
                       CartItemRepository cartItemRepository,
                       MenuServiceClient menuServiceClient,
                       CartPricingService pricingService,
                       CartCacheService cacheService,
                       AppProperties appProperties) {
        this(cartRepository, cartItemRepository, menuServiceClient, pricingService, cacheService, appProperties, null);
    }

    @Autowired
    public CartService(CartRepository cartRepository,
                       CartItemRepository cartItemRepository,
                       MenuServiceClient menuServiceClient,
                       CartPricingService pricingService,
                       CartCacheService cacheService,
                       AppProperties appProperties,
                       PlatformTransactionManager txManager) {
        this.cartRepository = cartRepository;
        this.cartItemRepository = cartItemRepository;
        this.menuServiceClient = menuServiceClient;
        this.pricingService = pricingService;
        this.cacheService = cacheService;
        this.appProperties = appProperties;
        this.transactionTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
        if (txManager != null) {
            TransactionTemplate readOnly = new TransactionTemplate(txManager);
            readOnly.setReadOnly(true);
            this.readOnlyTransactionTemplate = readOnly;
        } else {
            this.readOnlyTransactionTemplate = null;
        }
    }

    @Transactional
    public CartResponse createOrGetActiveCart(UUID userId, UUID restaurantId) {
        Cart cart = cartRepository
                .findFirstByUserIdAndRestaurantIdAndStatusOrderByUpdatedAtDesc(userId, restaurantId, CartStatus.ACTIVE)
                .orElseGet(() -> cartRepository.save(Cart.builder()
                        .userId(userId)
                        .restaurantId(restaurantId)
                        .status(CartStatus.ACTIVE)
                        .build()));
        CartResponse response = toResponse(cart);
        cacheService.put(response);
        return response;
    }

    @Transactional(readOnly = true)
    public List<CartResponse> getActiveCarts(UUID userId, UUID restaurantId) {
        if (restaurantId != null) {
            return cartRepository
                    .findFirstByUserIdAndRestaurantIdAndStatusOrderByUpdatedAtDesc(userId, restaurantId, CartStatus.ACTIVE)
                    .map(cart -> List.of(toResponse(cart)))
                    .orElseGet(List::of);
        }
        return cartRepository.findByUserIdAndStatusOrderByUpdatedAtDesc(userId, CartStatus.ACTIVE).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public CartResponse getCart(UUID userId, UUID cartId) {
        var cached = cacheService.get(userId, cartId);
        if (cached.isPresent()) {
            return cached.get();
        }
        Cart cart = findOwnedCart(userId, cartId);
        return toResponse(cart);
    }

    public CartResponse addItem(UUID userId, UUID cartId, AddCartItemRequest request) {
        validateQuantity(request.quantity());
        // Fetch remote menu snapshot OUTSIDE the database transaction
        MenuItemSnapshot snapshot = fetchAvailableItem(request.menuItemId());
        if (transactionTemplate != null) {
            CartResponse response = transactionTemplate.execute(
                    status -> persistAddedItem(userId, cartId, request.quantity(), snapshot));
            cacheService.evict(userId, cartId);
            return response;
        }
        CartResponse response = persistAddedItem(userId, cartId, request.quantity(), snapshot);
        cacheService.evict(userId, cartId);
        return response;
    }

    private CartResponse persistAddedItem(UUID userId, UUID cartId, int quantityToAdd, MenuItemSnapshot snapshot) {
        Cart cart = cartRepository.findByIdForUpdate(cartId)
                .orElseGet(() -> findOwnedCart(userId, cartId));
        if (!cart.getUserId().equals(userId)) {
            throw new ForbiddenOperationException("You do not have access to this cart");
        }
        if (cart.getStatus() != CartStatus.ACTIVE) {
            throw new ConflictException("CART_NOT_ACTIVE", "Cart is not active");
        }
        if (!cart.getRestaurantId().equals(snapshot.restaurantId())) {
            throw new ConflictException("RESTAURANT_MISMATCH",
                    "Cannot add an item from a different restaurant to this cart");
        }
        BigDecimal normalizedPrice = snapshot.currentPrice().setScale(2, RoundingMode.HALF_UP);
        CartItem existing = cartItemRepository.findByCart_IdAndMenuItemId(cartId, snapshot.itemId()).orElse(null);
        if (existing != null) {
            int newQuantity = existing.getQuantity() + quantityToAdd;
            validateQuantity(newQuantity);
            existing.setQuantity(newQuantity);
            existing.setItemName(snapshot.name());
            existing.setUnitPrice(normalizedPrice);
            cartItemRepository.save(existing);
        } else {
            CartItem item = CartItem.builder()
                    .menuItemId(snapshot.itemId())
                    .itemName(snapshot.name())
                    .unitPrice(normalizedPrice)
                    .quantity(quantityToAdd)
                    .build();
            cart.addItem(item);
        }
        Cart saved = cartRepository.saveAndFlush(cart);
        return toResponse(saved);
    }

    @Transactional
    public CartResponse updateItemQuantity(UUID userId, UUID cartId, UUID itemId, int quantity) {
        validateQuantity(quantity);
        Cart cart = findOwnedActiveCart(userId, cartId);
        CartItem item = cartItemRepository.findByIdAndCart_Id(itemId, cartId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart item not found: " + itemId));
        item.setQuantity(quantity);
        cartItemRepository.save(item);
        Cart saved = cartRepository.saveAndFlush(cart);
        CartResponse response = toResponse(saved);
        cacheService.evict(userId, cartId);
        return response;
    }

    @Transactional
    public CartResponse removeItem(UUID userId, UUID cartId, UUID itemId) {
        Cart cart = findOwnedActiveCart(userId, cartId);
        CartItem item = cartItemRepository.findByIdAndCart_Id(itemId, cartId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart item not found: " + itemId));
        cart.removeItem(item);
        Cart saved = cartRepository.saveAndFlush(cart);
        CartResponse response = toResponse(saved);
        cacheService.evict(userId, cartId);
        return response;
    }

    @Transactional
    public void clearCart(UUID userId, UUID cartId) {
        Cart cart = findOwnedActiveCart(userId, cartId);
        cart.getItems().clear();
        cartRepository.saveAndFlush(cart);
        cacheService.evict(userId, cartId);
    }

    public CartValidationResponse validateCart(UUID userId, UUID cartId) {
        // Load cart + items inside a short read-only transaction, then call MenuService outside the TX
        CartSnapshot cartSnapshot = readOnlyTransactionTemplate != null
                ? readOnlyTransactionTemplate.execute(status -> snapshotCart(userId, cartId))
                : snapshotCart(userId, cartId);

        if (cartSnapshot.items().isEmpty()) {
            return new CartValidationResponse(false, List.of(), List.of(),
                    BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), "Cart is empty");
        }
        List<UUID> itemIds = cartSnapshot.items().stream().map(CartItemSnapshot::menuItemId).toList();
        Map<UUID, MenuItemSnapshot> snapshots = menuServiceClient.lookupItems(itemIds);

        List<CartValidationResponse.PriceChange> priceChanges = new ArrayList<>();
        List<UUID> unavailable = new ArrayList<>();
        BigDecimal refreshedSubtotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        for (CartItemSnapshot item : cartSnapshot.items()) {
            MenuItemSnapshot snapshot = snapshots.get(item.menuItemId());
            if (snapshot == null || !snapshot.active() || !snapshot.available()
                    || !cartSnapshot.restaurantId().equals(snapshot.restaurantId())) {
                unavailable.add(item.menuItemId());
                continue;
            }
            BigDecimal currentPrice = snapshot.currentPrice().setScale(2, RoundingMode.HALF_UP);
            if (item.unitPrice().compareTo(currentPrice) != 0) {
                priceChanges.add(new CartValidationResponse.PriceChange(
                        item.menuItemId(), snapshot.name(), item.unitPrice(), currentPrice));
            }
            refreshedSubtotal = refreshedSubtotal.add(pricingService.lineTotal(currentPrice, item.quantity()));
        }

        boolean valid = unavailable.isEmpty() && priceChanges.isEmpty();
        String message = valid
                ? "Cart is valid for checkout"
                : "Cart requires review: some items are unavailable or changed price";
        return new CartValidationResponse(valid, priceChanges, unavailable, refreshedSubtotal, message);
    }

    private CartSnapshot snapshotCart(UUID userId, UUID cartId) {
        Cart cart = findOwnedActiveCart(userId, cartId);
        List<CartItemSnapshot> items = cart.getItems().stream()
                .map(i -> new CartItemSnapshot(i.getMenuItemId(), i.getUnitPrice(), i.getQuantity()))
                .toList();
        return new CartSnapshot(cart.getRestaurantId(), items);
    }

    private MenuItemSnapshot fetchAvailableItem(UUID menuItemId) {
        Map<UUID, MenuItemSnapshot> lookup = menuServiceClient.lookupItems(List.of(menuItemId));
        MenuItemSnapshot snapshot = lookup.get(menuItemId);
        if (snapshot == null) {
            throw new ResourceNotFoundException("Menu item not found: " + menuItemId);
        }
        if (!snapshot.active() || !snapshot.available()) {
            throw new ConflictException("ITEM_UNAVAILABLE", "Menu item is currently unavailable");
        }
        if (snapshot.currentPrice() == null || snapshot.currentPrice().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ConflictException("INVALID_ITEM_PRICE", "Menu item does not have a valid price");
        }
        return snapshot;
    }

    private void validateQuantity(int quantity) {
        int max = appProperties.getCart().getMaxItemQuantity();
        if (quantity < 1 || quantity > max) {
            throw new BusinessException("INVALID_QUANTITY",
                    "Quantity must be between 1 and " + max);
        }
    }

    private Cart findOwnedCart(UUID userId, UUID cartId) {
        Cart cart = cartRepository.findById(cartId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart not found: " + cartId));
        if (!cart.getUserId().equals(userId)) {
            throw new ForbiddenOperationException("You do not have access to this cart");
        }
        return cart;
    }

    private Cart findOwnedActiveCart(UUID userId, UUID cartId) {
        Cart cart = findOwnedCart(userId, cartId);
        if (cart.getStatus() != CartStatus.ACTIVE) {
            throw new ConflictException("CART_NOT_ACTIVE", "Cart is not active");
        }
        return cart;
    }

    private CartResponse toResponse(Cart cart) {
        return new CartResponse(
                cart.getId(),
                cart.getUserId(),
                cart.getRestaurantId(),
                cart.getStatus(),
                pricingService.toItemResponses(cart),
                pricingService.subtotal(cart),
                pricingService.totalItemCount(cart),
                cart.getCreatedAt(),
                cart.getUpdatedAt());
    }

    private record CartSnapshot(UUID restaurantId, List<CartItemSnapshot> items) {
    }

    private record CartItemSnapshot(UUID menuItemId, BigDecimal unitPrice, int quantity) {
    }
}
