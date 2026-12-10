ALTER TABLE demo_account
    ADD COLUMN session_id UUID,
    ADD COLUMN hard_expires_at TIMESTAMPTZ,
    ADD COLUMN refresh_hash CHAR(64) UNIQUE,
    ADD COLUMN reset_pending BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT demo_account_session_consistency CHECK (
        (session_id IS NULL AND hard_expires_at IS NULL AND refresh_hash IS NULL AND NOT reset_pending)
        OR (session_id IS NOT NULL AND hard_expires_at IS NOT NULL
            AND (reset_pending = (refresh_hash IS NULL)))
    );

-- Keep successful request IDs across Redis restarts so a retry never consumes another account.
CREATE TABLE demo_login_request (request_id UUID PRIMARY KEY);
