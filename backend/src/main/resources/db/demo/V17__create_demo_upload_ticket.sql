CREATE TABLE demo_upload_ticket
(
    id           UUID PRIMARY KEY,
    user_id      BIGINT NOT NULL REFERENCES demo_account (user_id),
    session_id   UUID NOT NULL,
    object_key   VARCHAR(120) NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    size_bytes   BIGINT NOT NULL CHECK (size_bytes > 0),
    expires_at   TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_demo_upload_ticket_user ON demo_upload_ticket (user_id);
