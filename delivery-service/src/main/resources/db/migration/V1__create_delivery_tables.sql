CREATE TABLE drivers (
    id BINARY(16) NOT NULL,
    user_id BINARY(16) NOT NULL,
    name VARCHAR(150) NOT NULL,
    phone VARCHAR(30) NOT NULL,
    vehicle_type VARCHAR(20) NOT NULL,
    vehicle_number VARCHAR(30) NOT NULL,
    status VARCHAR(20) NOT NULL,
    avg_rating DECIMAL(2, 1) NOT NULL DEFAULT 5.0,
    total_deliveries INT NOT NULL DEFAULT 0,
    acceptance_rate DECIMAL(3, 2) NOT NULL DEFAULT 1.00,
    current_lat DECIMAL(10, 7),
    current_lng DECIMAL(10, 7),
    last_location_at TIMESTAMP(6),
    last_delivery_at TIMESTAMP(6),
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_drivers_user UNIQUE (user_id),
    INDEX idx_drivers_status (status)
);

CREATE TABLE deliveries (
    id BINARY(16) NOT NULL,
    order_id BINARY(16) NOT NULL,
    user_id BINARY(16),
    restaurant_id BINARY(16) NOT NULL,
    driver_id BINARY(16),
    pickup_lat DECIMAL(10, 7),
    pickup_lng DECIMAL(10, 7),
    dropoff_lat DECIMAL(10, 7),
    dropoff_lng DECIMAL(10, 7),
    status VARCHAR(30) NOT NULL,
    eta_minutes INT,
    distance_km DECIMAL(8, 2),
    earnings DECIMAL(10, 2) NOT NULL DEFAULT 50.00,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_deliveries_order UNIQUE (order_id),
    INDEX idx_deliveries_driver_status (driver_id, status)
);

CREATE TABLE delivery_offers (
    id BINARY(16) NOT NULL,
    delivery_id BINARY(16) NOT NULL,
    driver_id BINARY(16) NOT NULL,
    score DECIMAL(8, 4) NOT NULL,
    status VARCHAR(20) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_offers_delivery FOREIGN KEY (delivery_id) REFERENCES deliveries (id) ON DELETE CASCADE,
    INDEX idx_offers_delivery_status (delivery_id, status),
    INDEX idx_offers_driver_status (driver_id, status)
);

CREATE TABLE processed_events (
    event_id VARCHAR(128) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    processed_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (event_id)
);

CREATE TABLE delivery_outbox (
    id BINARY(16) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    aggregate_id BINARY(16) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    payload VARCHAR(4000) NOT NULL,
    published BOOLEAN NOT NULL DEFAULT FALSE,
    attempts INT NOT NULL DEFAULT 0,
    last_error VARCHAR(500),
    created_at TIMESTAMP(6) NOT NULL,
    published_at TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_delivery_outbox_event UNIQUE (event_id),
    INDEX idx_delivery_outbox_pending (published, created_at)
);
