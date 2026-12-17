package com.whattocook.ai.service;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 사용자별 LLM 호출 한도. 여러 인스턴스가 같은 한도를 보도록 Redis에 센다.
 * 첫 요청부터 window 동안 maxRequests까지 허용한다(고정 창). INCR과 만료 설정을 Lua로 묶어, 만료 없는 키가 남아 영구 차단되는 일을 막는다.
 * shortcut: 창 경계에서 최대 2배까지 몰릴 수 있다, 엄밀한 제한이 필요하면 sorted set 기반 슬라이딩 윈도우로 바꾼다.
 */
@Component
@RequiredArgsConstructor
public class AiRateLimiter {

    private static final String KEY_PREFIX = "ai:rate-limit:";
    private static final RedisScript<Long> INCREMENT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
                redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return count
            """, Long.class);
    /** 키가 없을 때 DECR하면 만료 없는 키가 생겨 영구 차단될 수 있으므로, 있을 때만 줄인다. */
    private static final RedisScript<Long> REFUND = RedisScript.of("""
            if redis.call('EXISTS', KEYS[1]) == 1 then
                return redis.call('DECR', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final AiRecipeProperties properties;

    public void clear(long userId) {
        redisTemplate.delete(KEY_PREFIX + userId);
    }

    /** 한도를 넘은 사용자가 다시 요청할 수 있을 때까지 남은 시간(현재 창이 끝나는 시각까지). */
    public Duration retryAfter(Long userId) {
        Long millis = redisTemplate.getExpire(KEY_PREFIX + userId, TimeUnit.MILLISECONDS);
        // 그새 창이 끝났으면(-2) 바로 다시 요청해도 된다. Retry-After 최솟값(1초)으로 나간다.
        return millis == null || millis < 0 ? Duration.ZERO : Duration.ofMillis(millis);
    }

    /** LLM을 부르지 못한 요청(대기열 포화·대기 초과)을 한도에서 되돌린다. 창이 이미 끝났으면 아무것도 하지 않는다. */
    public void refund(Long userId) {
        redisTemplate.execute(REFUND, List.of(KEY_PREFIX + userId));
    }

    /** @return 한도 안이면 true. 호출할 때마다 한 번으로 센다. */
    public boolean tryAcquire(Long userId) {
        AiRecipeProperties.RateLimit limit = properties.rateLimit();
        Long count = redisTemplate.execute(INCREMENT, List.of(KEY_PREFIX + userId),
                String.valueOf(limit.window().toMillis()));
        return count != null && count <= limit.maxRequests();
    }
}
