ALTER TABLE refresh_tokens
    ADD CONSTRAINT uk_refresh_tokens_token_hash UNIQUE (token_hash);

CREATE INDEX idx_refresh_tokens_expiry_revoked
    ON refresh_tokens (expiry_date, revoked);
