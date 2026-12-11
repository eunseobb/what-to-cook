CREATE TABLE demo_account
(
    slot    SMALLINT PRIMARY KEY CHECK (slot BETWEEN 1 AND 10),
    user_id BIGINT NOT NULL UNIQUE REFERENCES users (id)
);

-- No password or social account is associated with a demo user.
WITH demo_users AS (
    INSERT INTO users (email, password, nickname, created_at, updated_at)
    SELECT 'demo-' || lpad(n::text, 2, '0') || '@example.invalid',
           NULL, '체험 계정 ' || n, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
    FROM generate_series(1, 10) AS slots(n)
    RETURNING id, email
)
INSERT INTO demo_account (slot, user_id)
SELECT substring(email FROM '^demo-([0-9]+)@')::smallint, id
FROM demo_users;
