-- 재료 추가 요청(F1-4). 마스터에 없는 재료를 사용자가 요청한다. 운영자는 normalized_name별 요청 수로 반영 순서를 정한다.
-- 같은 사용자가 같은 이름(정규화 기준)을 다시 요청해도 한 행만 남는다.
CREATE TABLE ingredient_request
(
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name            VARCHAR(30)  NOT NULL,
    normalized_name VARCHAR(30)  NOT NULL,
    created_at      TIMESTAMP(6) NOT NULL,
    CONSTRAINT uk_ingredient_request_user_name UNIQUE (user_id, normalized_name)
);

-- 운영자 집계(GROUP BY normalized_name)용
CREATE INDEX idx_ingredient_request_normalized_name ON ingredient_request (normalized_name);
