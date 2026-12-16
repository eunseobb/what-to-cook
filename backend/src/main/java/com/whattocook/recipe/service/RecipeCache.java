package com.whattocook.recipe.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.whattocook.global.common.CursorPageResponse;
import com.whattocook.recipe.domain.RecipeSource;
import com.whattocook.recipe.dto.RecipeDetailResponse;
import com.whattocook.recipe.dto.RecipeSummaryResponse;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 레시피 상세와 인기 목록 첫 페이지의 Redis 캐시.
 * <ul>
 *   <li>상세: 내용·상태(삭제·숨김)·좋아요 수가 바뀌면 커밋 뒤 키를 지운다. TTL은 지우기 실패에 대비한 상한이다.</li>
 *   <li>인기 목록: 조건 조합마다 키가 생겨 하나씩 지우지 않고 짧은 TTL로만 갱신한다.</li>
 * </ul>
 * Redis 오류는 캐시 미스로 보고 DB 조회로 넘어간다. 캐시 때문에 요청이 실패하지 않게 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecipeCache {

    static final String DETAIL_KEY_PREFIX = "recipe:detail:";
    static final String POPULAR_KEY_PREFIX = "recipe:popular:";

    private static final TypeReference<RecipeDetailResponse> DETAIL_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<CursorPageResponse<RecipeSummaryResponse>> PAGE_TYPE = new TypeReference<>() {
    };

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final RecipeCacheProperties properties;

    public Optional<RecipeDetailResponse> getDetail(Long recipeId) {
        return read(DETAIL_KEY_PREFIX + recipeId, DETAIL_TYPE);
    }

    public void putDetail(RecipeDetailResponse detail) {
        write(DETAIL_KEY_PREFIX + detail.id(), detail, properties.detailTtl());
    }

    /**
     * 트랜잭션 안이면 커밋 뒤에 지운다. 커밋 전에 지우면 그 사이 조회가 옛 값을 다시 채운다.
     * shortcut: 커밋 직전에 DB를 읽은 조회가 지운 뒤에 옛 값을 쓰면 TTL까지 남는다, 문제가 되면 지연 이중 삭제를 붙인다.
     */
    public void evictDetail(Collection<Long> recipeIds) {
        if (recipeIds.isEmpty()) {
            return;
        }
        List<String> keys = recipeIds.stream().map(id -> DETAIL_KEY_PREFIX + id).toList();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    delete(keys);
                }
            });
        } else {
            delete(keys);
        }
    }

    public void evictDetail(Long recipeId) {
        evictDetail(List.of(recipeId));
    }

    /** 같은 조건이면 태그 순서·중복과 상관없이 같은 키가 되도록 정렬한다. */
    public static String popularKey(List<Long> tagIds, Integer days, RecipeSource source, int size) {
        String tags = tagIds == null ? "" : tagIds.stream().distinct().sorted().map(String::valueOf)
                .collect(Collectors.joining(","));
        return "tags=" + tags + ":days=" + days + ":source=" + source + ":size=" + size;
    }

    public Optional<CursorPageResponse<RecipeSummaryResponse>> getPopular(String key) {
        return read(POPULAR_KEY_PREFIX + key, PAGE_TYPE);
    }

    public void putPopular(String key, CursorPageResponse<RecipeSummaryResponse> page) {
        write(POPULAR_KEY_PREFIX + key, page, properties.popularTtl());
    }

    private <T> Optional<T> read(String key, TypeReference<T> type) {
        try {
            String json = redisTemplate.opsForValue().get(key);
            return json == null ? Optional.empty() : Optional.of(objectMapper.readValue(json, type));
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("레시피 캐시 읽기 실패, DB에서 조회한다: {}", key, e);
            return Optional.empty();
        }
    }

    private void write(String key, Object value, Duration ttl) {
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), ttl);
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("레시피 캐시 쓰기 실패: {}", key, e);
        }
    }

    private void delete(List<String> keys) {
        try {
            redisTemplate.delete(keys);
        } catch (DataAccessException e) {
            log.warn("레시피 캐시 삭제 실패, TTL이 지나면 갱신된다: {}", keys, e);
        }
    }
}
