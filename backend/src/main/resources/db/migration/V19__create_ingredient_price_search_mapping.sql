-- 네이버 쇼핑 가격 수집용 재료별 검색 매핑. 사람이 관리한다(매핑이 없는 재료는 수집하지 않는다).
-- 포장 단위 환산은 ingredient_unit_conversion(예: 양파 1개 = 200g)과 g·kg·ml·L 표준 환산을 함께 쓴다.
-- V15~V18은 demo 전용 마이그레이션(db/demo)이 쓰므로 V19부터 이어 간다.
CREATE TABLE ingredient_price_search_mapping
(
    ingredient_id    BIGINT       PRIMARY KEY REFERENCES ingredient (id) ON DELETE CASCADE,
    search_query     VARCHAR(100) NOT NULL,
    category_keyword VARCHAR(50),  -- 검색 결과 category1~4 중 하나와 같아야 하는 이름 (예: 채소). 비우면 거르지 않는다.
    exclude_keywords VARCHAR(200), -- 상품명에 들어 있으면 거르는 단어, '|'로 구분 (예: 즙|분말)
    enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMP(6) NOT NULL,
    updated_at       TIMESTAMP(6) NOT NULL
);
