-- Remember which session a login request created, so a retry after a lost response gets that session back.
ALTER TABLE demo_login_request
    ADD COLUMN user_id BIGINT,
    ADD COLUMN session_id UUID,
    ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT now();
