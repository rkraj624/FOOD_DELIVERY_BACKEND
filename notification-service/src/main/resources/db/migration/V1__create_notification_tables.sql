CREATE TABLE notifications (
    id BINARY(16) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    recipient_id BINARY(16) NOT NULL,
    recipient_type VARCHAR(20) NOT NULL,
    channel VARCHAR(20) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    title VARCHAR(200) NOT NULL,
    body VARCHAR(1000) NOT NULL,
    status VARCHAR(20) NOT NULL,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    error_message VARCHAR(500),
    created_at TIMESTAMP(6) NOT NULL,
    sent_at TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_notifications_event_id UNIQUE (event_id),
    INDEX idx_notifications_recipient_created (recipient_id, created_at DESC)
);
