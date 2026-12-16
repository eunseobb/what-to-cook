package com.whattocook.price.service;

import com.whattocook.price.domain.PriceSource;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 재료별 최신 가격 Redis 캐시. 해시 price:ingredient:{id} = {pricePerBaseUnit, source, referencedAt}.
 * 수집이 실패하면 덮어쓰지 않아 마지막 값이 남도록 만료를 두지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IngredientPriceCache {

    static final String KEY_PREFIX = "price:ingredient:";

    /** 키가 없을 때만 채운다. EXISTS와 HSET 사이에 배치가 새 가격을 써도 덮지 않게 한 번에 실행한다. */
    private static final RedisScript<Long> PUT_IF_ABSENT = RedisScript.of("""
            if redis.call('EXISTS', KEYS[1]) == 1 then return 0 end
            redis.call('HSET', KEYS[1], 'pricePerBaseUnit', ARGV[1], 'source', ARGV[2], 'referencedAt', ARGV[3])
            return 1
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    /** 캐시 갱신 실패는 DB 저장을 되돌리지 않는다. 다음 수집에서 다시 덮어쓴다. */
    public void put(Long ingredientId, BigDecimal pricePerBaseUnit, PriceSource source, LocalDateTime referencedAt) {
        try {
            redisTemplate.opsForHash().putAll(KEY_PREFIX + ingredientId, Map.of(
                    "pricePerBaseUnit", pricePerBaseUnit.toPlainString(),
                    "source", source.name(),
                    "referencedAt", referencedAt.toString()));
        } catch (DataAccessException e) {
            log.warn("가격 캐시 갱신 실패: ingredientId={}, error={}", ingredientId, e.getMessage());
        }
    }

    /** 캐시 미스를 DB 값으로 채운다. 그새 수집 배치가 쓴 최신 가격이 있으면 그대로 둔다. 실패는 다음 조회에서 다시 채운다. */
    public void putIfAbsent(Long ingredientId, BigDecimal pricePerBaseUnit, PriceSource source,
                            LocalDateTime referencedAt) {
        try {
            redisTemplate.execute(PUT_IF_ABSENT, List.of(KEY_PREFIX + ingredientId),
                    pricePerBaseUnit.toPlainString(), source.name(), referencedAt.toString());
        } catch (DataAccessException e) {
            log.warn("가격 캐시 채우기 실패: ingredientId={}, error={}", ingredientId, e.getMessage());
        }
    }

    /** 캐시에 없거나 Redis를 읽지 못하면(값이 깨진 경우 포함) 빈 값을 준다. 호출 쪽이 DB 최신값으로 대신한다. */
    public Optional<PriceSnapshot> get(Long ingredientId) {
        try {
            Map<Object, Object> hash = redisTemplate.opsForHash().entries(KEY_PREFIX + ingredientId);
            if (hash.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(new PriceSnapshot(new BigDecimal((String) hash.get("pricePerBaseUnit")),
                    PriceSource.valueOf((String) hash.get("source")),
                    LocalDateTime.parse((String) hash.get("referencedAt"))));
        } catch (RuntimeException e) {
            log.warn("가격 캐시 조회 실패: ingredientId={}, error={}", ingredientId, e.getMessage());
            return Optional.empty();
        }
    }
}
