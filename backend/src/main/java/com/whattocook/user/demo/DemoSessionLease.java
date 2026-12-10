package com.whattocook.user.demo;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
@Profile("demo")
@RequiredArgsConstructor
class DemoSessionLease {

    static final Duration IDLE_TIMEOUT = Duration.ofMinutes(30);
    private static final RedisScript<Long> CLAIM = RedisScript.of("""
            if redis.call('SET', KEYS[1], ARGV[1], 'NX', 'EX', ARGV[2]) then return 1 end
            return 0
            """, Long.class);
    private static final RedisScript<Long> TOUCH = RedisScript.of("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            return redis.call('PEXPIRE', KEYS[1], ARGV[2])
            """, Long.class);
    private static final RedisScript<Long> RELEASE = RedisScript.of("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            return redis.call('DEL', KEYS[1])
            """, Long.class);

    private final StringRedisTemplate redis;

    boolean claim(long userId, UUID sessionId) {
        return run(CLAIM, userId, sessionId.toString(), Long.toString(IDLE_TIMEOUT.toSeconds()));
    }

    boolean isOwner(long userId, UUID sessionId) {
        return sessionId.toString().equals(redis.opsForValue().get(key(userId)));
    }

    boolean touch(long userId, UUID sessionId, Duration remaining) {
        long ttl = Math.min(IDLE_TIMEOUT.toMillis(), remaining.toMillis());
        return ttl > 0 && run(TOUCH, userId, sessionId.toString(), Long.toString(ttl));
    }

    boolean release(long userId, UUID sessionId) {
        return run(RELEASE, userId, sessionId.toString());
    }

    private boolean run(RedisScript<Long> script, long userId, String... args) {
        Long result = redis.execute(script, List.of(key(userId)), (Object[]) args);
        if (result == null) {
            throw new DataAccessResourceFailureException("Demo lease result unavailable");
        }
        return result == 1;
    }

    private static String key(long userId) {
        return "demo:session:lease:" + userId;
    }
}
