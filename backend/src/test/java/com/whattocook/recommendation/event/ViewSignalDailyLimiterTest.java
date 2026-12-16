package com.whattocook.recommendation.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** 실제 Redis(Testcontainers)에서 상세 조회 신호의 하루 1회 반영을 확인한다. */
@Testcontainers(disabledWithoutDocker = true)
class ViewSignalDailyLimiterTest {

    @Container
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redisTemplate;
    private static ViewSignalDailyLimiter limiter;

    @BeforeAll
    static void setUp() {
        connectionFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        redisTemplate = new StringRedisTemplate(connectionFactory);
        limiter = new ViewSignalDailyLimiter(redisTemplate);
    }

    @AfterAll
    static void tearDown() {
        connectionFactory.destroy();
    }

    @Test
    @DisplayName("같은 사용자·레시피 조회는 한 번만, 다른 레시피나 다른 사용자는 따로 반영하고 키는 24시간 뒤 만료된다")
    void oncePerUserAndRecipe() {
        assertThat(limiter.shouldApply(view(1L, 10L))).isTrue();
        assertThat(limiter.shouldApply(view(1L, 10L))).isFalse();
        assertThat(limiter.shouldApply(view(1L, 11L))).isTrue();
        assertThat(limiter.shouldApply(view(2L, 10L))).isTrue();

        // 키가 만료되면(다음 날) 다시 반영된다.
        assertThat(redisTemplate.getExpire("taste:view:1:10", TimeUnit.SECONDS))
                .isBetween(ViewSignalDailyLimiter.TTL.toSeconds() - 5, ViewSignalDailyLimiter.TTL.toSeconds());
        redisTemplate.delete("taste:view:1:10");
        assertThat(limiter.shouldApply(view(1L, 10L))).isTrue();
    }

    @Test
    @DisplayName("demo 세션이 바뀌면 같은 계정·레시피라도 다시 반영한다")
    void demoSessionsCountSeparately() {
        UUID prior = UUID.randomUUID();
        assertThat(limiter.shouldApply(view(5L, 10L), prior)).isTrue();
        assertThat(limiter.shouldApply(view(5L, 10L), prior)).isFalse();
        assertThat(limiter.shouldApply(view(5L, 10L), UUID.randomUUID())).isTrue();
    }

    @Test
    @DisplayName("VIEW가 아닌 신호는 횟수를 세지 않고 항상 반영한다")
    void otherSignalsAlwaysApply() {
        TasteSignalEvent like = new TasteSignalEvent(3L, 10L, TasteSignal.LIKE);
        assertThat(limiter.shouldApply(like)).isTrue();
        assertThat(limiter.shouldApply(like)).isTrue();
    }

    @Test
    @DisplayName("Redis에 닿지 못하면 반영하지 않는다")
    void redisFailureSkips() {
        LettuceConnectionFactory broken = new LettuceConnectionFactory("localhost", 1);
        broken.afterPropertiesSet();
        try {
            assertThat(new ViewSignalDailyLimiter(new StringRedisTemplate(broken)).shouldApply(view(1L, 10L))).isFalse();
        } finally {
            broken.destroy();
        }
    }

    private static TasteSignalEvent view(Long userId, Long recipeId) {
        return new TasteSignalEvent(userId, recipeId, TasteSignal.VIEW);
    }
}
