package com.whattocook.user.demo;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
@Profile("demo")
@RequiredArgsConstructor
class DemoLoginRequestGuard {

    private static final String PREFIX = "demo:login:";
    private static final long MAX_REQUESTS_PER_MINUTE = 60;
    private static final Duration DUPLICATE_WINDOW = Duration.ofSeconds(3);
    private static final RedisScript<Long> INCREMENT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
                redis.call('EXPIRE', KEYS[1], 60)
            end
            return count
            """, Long.class);

    private final StringRedisTemplate redis;

    void check(UUID requestId) {
        Long count = redis.execute(INCREMENT, List.of(PREFIX + "rate"));
        if (count == null) {
            throw new BusinessException(ErrorCode.DEMO_LOGIN_UNAVAILABLE);
        }
        if (count > MAX_REQUESTS_PER_MINUTE) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS);
        }
        Boolean accepted = redis.opsForValue().setIfAbsent(PREFIX + "request:" + requestId, "1", DUPLICATE_WINDOW);
        if (accepted == null) {
            throw new BusinessException(ErrorCode.DEMO_LOGIN_UNAVAILABLE);
        }
        if (!accepted) {
            throw new BusinessException(ErrorCode.DEMO_LOGIN_IN_PROGRESS);
        }
    }
}
