package com.whattocook.ingredient.service;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 사용자별 재료 추가 요청 한도. AiRateLimiter와 같은 방식(Redis 고정 창, INCR+PEXPIRE를 Lua로 묶음)이다.
 * shortcut: AiRateLimiter와 Lua 스크립트가 겹친다, 한도가 세 군데 이상 생기면 global 공용 리미터로 합친다.
 */
@Component
@RequiredArgsConstructor
public class IngredientRequestRateLimiter {

    private static final String KEY_PREFIX = "ingredient-request:rate-limit:";
    private static final RedisScript<Long> INCREMENT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
                redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return count
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final IngredientRequestProperties properties;

    public void clear(long userId) {
        redisTemplate.delete(KEY_PREFIX + userId);
    }

    /** @return 한도 안이면 true. 호출할 때마다 한 번으로 센다. */
    public boolean tryAcquire(Long userId) {
        Long count = redisTemplate.execute(INCREMENT, List.of(KEY_PREFIX + userId),
                String.valueOf(properties.window().toMillis()));
        return count != null && count <= properties.maxRequests();
    }
}
