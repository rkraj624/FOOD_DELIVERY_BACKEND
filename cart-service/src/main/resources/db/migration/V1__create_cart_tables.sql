CREATE TABLE carts (
    id BINARY(16) NOT NULL,
    user_id BINARY(16) NOT NULL,
    restaurant_id BINARY(16) NOT NULL,
    status VARCHAR(20) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_carts_user_status (user_id, status),
    INDEX idx_carts_user_restaurant_status (user_id, restaurant_id, status),
    INDEX idx_carts_restaurant (restaurant_id)
);

CREATE TABLE cart_items (
    id BINARY(16) NOT NULL,
    cart_id BINARY(16) NOT NULL,
    menu_item_id BINARY(16) NOT NULL,
    item_name VARCHAR(150) NOT NULL,
    unit_price DECIMAL(10, 2) NOT NULL,
    quantity INT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_cart_items_cart_menu_item UNIQUE (cart_id, menu_item_id),
    CONSTRAINT fk_cart_items_cart FOREIGN KEY (cart_id) REFERENCES carts (id) ON DELETE CASCADE,
    CONSTRAINT chk_cart_items_quantity_positive CHECK (quantity > 0),
    INDEX idx_cart_items_cart (cart_id)
);
