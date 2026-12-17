package com.whattocook.ai.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.whattocook.ai.dto.AiRecipeJobStatus;
import com.whattocook.global.error.ErrorCode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 폴링용 AI 생성 작업 상태. 여러 인스턴스 중 어디로 폴링이 와도 보이게 Redis에 TTL과 함께 둔다.
 * 재료 집합 해시마다 생성 중인 작업 id를 하나만 두어(SET NX) 같은 해시의 동시 요청이 그 작업을 함께 폴링하게 한다.
 */
@Component
@RequiredArgsConstructor
public class AiRecipeJobStore {

    private static final String KEY_PREFIX = "ai:recipe-job:";
    private static final String IN_FLIGHT_PREFIX = "ai:recipe-in-flight:";
    /** 비어 있으면 내 작업 id를 걸고 nil을, 이미 있으면 그 작업 id를 돌려준다. 확인과 설정 사이에 키가 사라지는 틈이 없다. */
    private static final RedisScript<String> CLAIM = RedisScript.of("""
            if redis.call('SET', KEYS[1], ARGV[1], 'NX', 'PX', ARGV[2]) then
                return nil
            end
            return redis.call('GET', KEYS[1])
            """, String.class);
    /** 내가 건 작업 id일 때만 지운다. TTL이 지나 다른 요청이 새로 건 키를 지우지 않는다. */
    private static final RedisScript<Long> RELEASE = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AiRecipeProperties properties;

    public UUID create(Job job) {
        UUID jobId = UUID.randomUUID();
        save(jobId, job);
        return jobId;
    }

    public void save(UUID jobId, Job job) {
        try {
            redisTemplate.opsForValue().set(KEY_PREFIX + jobId, objectMapper.writeValueAsString(job), properties.jobTtl());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("AI 작업 상태를 직렬화할 수 없습니다.", e);
        }
    }

    public void delete(UUID jobId) {
        redisTemplate.delete(KEY_PREFIX + jobId);
    }

    /**
     * 해시의 생성 작업으로 jobId를 건다.
     *
     * @return 걸었으면 jobId, 이미 다른 작업이 생성 중이면 그 작업 id
     */
    public UUID claimInFlight(String hash, UUID jobId) {
        String current = redisTemplate.execute(CLAIM, List.of(IN_FLIGHT_PREFIX + hash), jobId.toString(),
                String.valueOf(properties.inFlightTtl().toMillis()));
        return current == null ? jobId : UUID.fromString(current);
    }

    /** 생성이 끝나거나 시작하지 못했을 때 부른다. 이후 같은 해시 요청은 저장된 레시피를 재사용하거나 새로 생성한다. */
    public void releaseInFlight(String hash, UUID jobId) {
        redisTemplate.execute(RELEASE, List.of(IN_FLIGHT_PREFIX + hash), jobId.toString());
    }

    /** 다른 사용자가 시작한 작업을 함께 폴링할 수 있게 한다. */
    public void addViewer(UUID jobId, Long userId, UUID demoSessionId) {
        String key = KEY_PREFIX + jobId + ":viewers";
        redisTemplate.opsForSet().add(key, viewer(userId, demoSessionId));
        redisTemplate.expire(key, properties.jobTtl());
    }

    public boolean isViewer(UUID jobId, Long userId, UUID demoSessionId) {
        return Boolean.TRUE.equals(redisTemplate.opsForSet()
                .isMember(KEY_PREFIX + jobId + ":viewers", viewer(userId, demoSessionId)));
    }

    private static String viewer(Long userId, UUID demoSessionId) {
        return userId + ":" + Objects.toString(demoSessionId, "");
    }

    public Optional<Job> find(UUID jobId) {
        String json = redisTemplate.opsForValue().get(KEY_PREFIX + jobId);
        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, Job.class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("AI 작업 상태를 읽을 수 없습니다: " + jobId, e);
        }
    }

    /**
     * @param userId    요청한 사용자. 다른 사용자는 조회할 수 없다.
     * @param recipeIds 완료 시 결과 레시피 id
     * @param errorCode 실패 시 원인. 그 밖에는 null
     */
    public record Job(Long userId, AiRecipeJobStatus status, List<Long> recipeIds, ErrorCode errorCode,
                      UUID demoSessionId) {

        public Job(Long userId, AiRecipeJobStatus status, List<Long> recipeIds) {
            this(userId, status, recipeIds, null, null);
        }

        public static Job failed(Long userId, ErrorCode errorCode) {
            return failed(userId, errorCode, null);
        }

        public static Job failed(Long userId, ErrorCode errorCode, UUID demoSessionId) {
            return new Job(userId, AiRecipeJobStatus.FAILED, List.of(), errorCode, demoSessionId);
        }
    }
}
