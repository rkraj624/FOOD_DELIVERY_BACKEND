CREATE TABLE menus (
    id BINARY(16) NOT NULL,
    restaurant_id BINARY(16) NOT NULL,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(1000) NULL,
    status VARCHAR(30) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX idx_menus_restaurant_id ON menus (restaurant_id);
CREATE INDEX idx_menus_restaurant_status ON menus (restaurant_id, status);

CREATE TABLE menu_categories (
    id BINARY(16) NOT NULL,
    menu_id BINARY(16) NOT NULL,
    name VARCHAR(120) NOT NULL,
    normalized_name VARCHAR(120) NOT NULL,
    description VARCHAR(500) NULL,
    display_order INT NOT NULL DEFAULT 0,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_menu_categories_menu FOREIGN KEY (menu_id) REFERENCES menus (id),
    CONSTRAINT uk_menu_categories_menu_normalized_name UNIQUE (menu_id, normalized_name)
);

CREATE INDEX idx_menu_categories_menu_id ON menu_categories (menu_id);
CREATE INDEX idx_menu_categories_menu_active_order ON menu_categories (menu_id, active, display_order);

CREATE TABLE menu_items (
    id BINARY(16) NOT NULL,
    category_id BINARY(16) NOT NULL,
    restaurant_id BINARY(16) NOT NULL,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(1000) NULL,
    price DECIMAL(10, 2) NOT NULL,
    image_url VARCHAR(500) NULL,
    is_vegetarian BOOLEAN NOT NULL DEFAULT FALSE,
    is_available BOOLEAN NOT NULL DEFAULT TRUE,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    display_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_menu_items_category FOREIGN KEY (category_id) REFERENCES menu_categories (id),
    CONSTRAINT chk_menu_items_price_positive CHECK (price > 0)
);

CREATE INDEX idx_menu_items_category_id ON menu_items (category_id);
CREATE INDEX idx_menu_items_restaurant_id ON menu_items (restaurant_id);
CREATE INDEX idx_menu_items_category_active_order ON menu_items (category_id, active, display_order);
CREATE INDEX idx_menu_items_restaurant_available ON menu_items (restaurant_id, active, is_available);
