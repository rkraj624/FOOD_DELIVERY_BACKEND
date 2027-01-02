ALTER TABLE restaurants
    ADD COLUMN cuisines VARCHAR(500),
    ADD COLUMN rating DECIMAL(2, 1) DEFAULT 0.0,
    ADD COLUMN avg_delivery_time_minutes INT DEFAULT 30,
    ADD COLUMN price_range VARCHAR(20),
    ADD COLUMN image_url VARCHAR(500);
