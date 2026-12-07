-- 행동 기반 취향 가중치(F3-2). 좋아요·저장·상세 조회·업로드한 레시피의 태그에 가중치를 더한다.
-- 온보딩 선호 태그(user_preference_tag)와 나눠 둬서 온보딩 수정이 행동 기록을 지우지 않게 한다.
-- weight는 updated_at 시점 값이다. 읽을 때와 더할 때 반감기만큼 감쇠시킨다.
CREATE TABLE user_behavior_tag_weight
(
    user_id    BIGINT           NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    tag_id     BIGINT           NOT NULL REFERENCES tag (id),
    weight     DOUBLE PRECISION NOT NULL,
    updated_at TIMESTAMP(6)     NOT NULL,
    PRIMARY KEY (user_id, tag_id)
);
