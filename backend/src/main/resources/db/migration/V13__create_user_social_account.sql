-- 소셜 로그인(F6-2). 소셜 계정으로만 가입한 사용자는 비밀번호가 없다.
ALTER TABLE users ALTER COLUMN password DROP NOT NULL;

-- 사용자와 연결된 소셜 계정. 제공자 안에서 사용자 식별자(provider_user_id)는 유일하다.
CREATE TABLE user_social_account
(
    id               BIGSERIAL PRIMARY KEY,
    user_id          BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    provider         VARCHAR(20)  NOT NULL,
    provider_user_id VARCHAR(255) NOT NULL,
    created_at       TIMESTAMP(6) NOT NULL,
    updated_at       TIMESTAMP(6) NOT NULL,
    CONSTRAINT uk_user_social_account_provider_user UNIQUE (provider, provider_user_id)
);

-- 사용자 FK. 사용자 삭제 시 연쇄 삭제에 쓴다.
CREATE INDEX idx_user_social_account_user_id ON user_social_account (user_id);
