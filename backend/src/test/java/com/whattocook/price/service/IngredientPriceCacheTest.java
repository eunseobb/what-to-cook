package com.whattocook.price.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.whattocook.price.domain.PriceSource;
import java.math.BigDecimal;
import java.time.LocalDateTime;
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

/** 실제 Redis(Testcontainers)에서 캐시 미스 채우기가 배치가 쓴 최신 가격을 덮지 않는지 확인한다. */
@Testcontainers(disabledWithoutDocker = true)
class IngredientPriceCacheTest {

    @Container
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    private static final LocalDateTime OLD = LocalDateTime.of(2026, 12, 15, 6, 0);
    private static final LocalDateTime NEW = LocalDateTime.of(2026, 12, 15, 18, 0);

    private static LettuceConnectionFactory connectionFactory;
    private static IngredientPriceCache cache;

    @BeforeAll
    static void setUp() {
        connectionFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        cache = new IngredientPriceCache(new StringRedisTemplate(connectionFactory));
    }

    @AfterAll
    static void tearDown() {
        connectionFactory.destroy();
    }

    @Test
    @DisplayName("putIfAbsent는 키가 없을 때만 채우고, 배치가 먼저 쓴 최신 가격은 덮지 않는다")
    void putIfAbsentKeepsNewerBatchPrice() {
        cache.put(1L, new BigDecimal("5"), PriceSource.NAVER_SHOPPING, NEW);
        cache.putIfAbsent(1L, new BigDecimal("3"), PriceSource.NAVER_SHOPPING, OLD);
        assertThat(cache.get(1L)).contains(new PriceSnapshot(new BigDecimal("5"), PriceSource.NAVER_SHOPPING, NEW));

        cache.putIfAbsent(2L, new BigDecimal("3"), PriceSource.NAVER_SHOPPING, OLD);
        assertThat(cache.get(2L)).contains(new PriceSnapshot(new BigDecimal("3"), PriceSource.NAVER_SHOPPING, OLD));
    }
}
