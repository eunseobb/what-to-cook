package com.whattocook.user.repository;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * Refresh 토큰 저장소 (Redis). 로그인 한 번이 세션 하나이고, 회전된 토큰은 모두 같은 세션에 묶인다.
 * <ul>
 *   <li>auth:refresh:{token} = "{userId}:{sessionId}" — 회전 뒤에도 남겨 두어, 이미 회전된 토큰으로도 세션을 찾는다.</li>
 *   <li>auth:session:{sessionId} = 현재 유효한 Refresh 토큰 — 이 값과 같은 토큰만 재발급에 쓸 수 있다.</li>
 * </ul>
 * 세션마다 키를 두므로 기기별로 여러 세션을 유지할 수 있다.
 * shortcut: 스크립트가 키 이름을 안에서 만들어 Redis Cluster에서는 슬롯이 어긋날 수 있다, 클러스터 모드로 가면 세션 ID 해시 태그로 키를 묶는다.
 */
@Repository
@RequiredArgsConstructor
public class RefreshTokenRepository {

    private static final String TOKEN_PREFIX = "auth:refresh:";
    private static final String SESSION_PREFIX = "auth:session:";

    // 현재 토큰인지 확인하고 새 토큰으로 바꾸는 것을 원자적으로 한다. 같은 토큰으로 동시에 재발급해도 하나만 성공한다.
    // 이전 토큰 키도 세션과 같은 TTL로 늘려, 만료 직전에 회전한 토큰으로도 로그아웃(세션 폐기)할 수 있게 한다.
    private static final RedisScript<String> ROTATE = RedisScript.of("""
            local owner = redis.call('GET', KEYS[1])
            if not owner then return false end
            local sessionId = string.match(owner, ':(.+)$')
            if not sessionId then return false end
            local session = ARGV[4] .. sessionId
            if redis.call('GET', session) ~= ARGV[1] then return false end
            redis.call('SET', session, ARGV[2], 'PX', ARGV[3])
            redis.call('SET', KEYS[2], owner, 'PX', ARGV[3])
            redis.call('PEXPIRE', KEYS[1], ARGV[3])
            return owner
            """, String.class);

    private final StringRedisTemplate redisTemplate;

    /** 로그인할 때 새 세션을 만든다. */
    public void save(String refreshToken, Long userId, Duration ttl) {
        String sessionId = UUID.randomUUID().toString();
        redisTemplate.opsForValue().set(SESSION_PREFIX + sessionId, refreshToken, ttl);
        redisTemplate.opsForValue().set(TOKEN_PREFIX + refreshToken, userId + ":" + sessionId, ttl);
    }

    /** 세션의 현재 토큰이면 새 토큰으로 바꾸고 userId를 돌려준다. 이미 회전됐거나 로그아웃된 토큰이면 비어 있다. */
    public Optional<Long> rotate(String refreshToken, String newRefreshToken, Duration ttl) {
        String owner = redisTemplate.execute(ROTATE, List.of(TOKEN_PREFIX + refreshToken, TOKEN_PREFIX + newRefreshToken),
                refreshToken, newRefreshToken, String.valueOf(ttl.toMillis()), SESSION_PREFIX);
        return Optional.ofNullable(owner).map(o -> Long.valueOf(o.substring(0, o.indexOf(':'))));
    }

    /** 토큰이 속한 세션을 없앤다. 이미 회전된 토큰이어도 그 뒤에 발급된 토큰까지 함께 무효가 된다. */
    public void deleteSession(String refreshToken) {
        String owner = redisTemplate.opsForValue().get(TOKEN_PREFIX + refreshToken);
        if (owner != null) {
            redisTemplate.delete(SESSION_PREFIX + owner.substring(owner.indexOf(':') + 1));
        }
    }
}
