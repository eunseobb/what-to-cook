package com.whattocook.recommendation.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 추천 목록의 순위 스냅샷. 첫 페이지에서 매긴 순위를 저장하고, 다음 페이지(커서)는 다시 점수를 매기지 않고 여기서 잘라 준다.
 * 그래서 페이지 사이에 좋아요·취향 점수가 바뀌어도 중복·누락이 없다.
 * 키는 사용자와 조회 조건으로 만들어 다른 사용자나 다른 조건의 커서가 섞이지 않는다.
 * Redis 오류는 스냅샷 없음으로 보고 순위를 새로 매긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RankingSnapshotStore {

    private static final String KEY_PREFIX = "recommendation:snapshot:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final RecommendationProperties properties;

    public void save(String key, List<?> ranked) {
        try {
            redisTemplate.opsForValue().set(KEY_PREFIX + key, objectMapper.writeValueAsString(ranked),
                    properties.snapshotTtl());
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("추천 순위 스냅샷 저장 실패: {}", key, e);
        }
    }

    public <T> Optional<List<T>> load(String key, Class<T> type) {
        try {
            String json = redisTemplate.opsForValue().get(KEY_PREFIX + key);
            return json == null ? Optional.empty() : Optional.of(objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, type)));
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("추천 순위 스냅샷 읽기 실패, 순위를 새로 매긴다: {}", key, e);
            return Optional.empty();
        }
    }
}
