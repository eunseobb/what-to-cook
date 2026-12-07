package com.whattocook.user.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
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

/** 실제 Redis(Testcontainers)에서 Refresh 토큰 회전과 세션 단위 로그아웃을 확인한다. */
@Testcontainers(disabledWithoutDocker = true)
class RefreshTokenRepositoryTest {

    private static final Duration TTL = Duration.ofMinutes(5);

    @Container
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static RefreshTokenRepository repository;

    @BeforeAll
    static void setUp() {
        connectionFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        repository = new RefreshTokenRepository(new StringRedisTemplate(connectionFactory));
    }

    @AfterAll
    static void tearDown() {
        connectionFactory.destroy();
    }

    @Test
    @DisplayName("현재 토큰만 회전할 수 있고, 회전된 이전 토큰은 다시 쓸 수 없다")
    void rotate() {
        repository.save("r1", 1L, TTL);

        assertThat(repository.rotate("r1", "r2", TTL)).contains(1L);
        assertThat(repository.rotate("r1", "r3", TTL)).isEmpty();
        assertThat(repository.rotate("r2", "r3", TTL)).contains(1L);
        assertThat(repository.rotate("unknown", "r4", TTL)).isEmpty();
    }

    @Test
    @DisplayName("이미 회전된 토큰으로 로그아웃해도 그 뒤에 발급된 토큰까지 무효가 된다")
    void logoutWithRotatedToken() {
        repository.save("a1", 1L, TTL);
        repository.rotate("a1", "a2", TTL);   // 응답을 받지 못해 클라이언트는 a2를 모르는 상황

        repository.deleteSession("a1");

        assertThat(repository.rotate("a2", "a3", TTL)).isEmpty();
    }

    @Test
    @DisplayName("만료 직전에 회전한 토큰은 원래 만료 시각이 지나도 로그아웃에 쓸 수 있다")
    void logoutWithRotatedTokenAfterItsOriginalExpiry() throws InterruptedException {
        repository.save("e1", 1L, Duration.ofMillis(500));
        // 재발급 응답 유실로 클라이언트는 e1만 가진 상황. 회전이 실패하면 아래 단언이 헛통과하므로 먼저 확인한다
        assertThat(repository.rotate("e1", "e2", TTL)).contains(1L);

        Thread.sleep(800);   // e1의 원래 만료 시각이 지남
        repository.deleteSession("e1");

        assertThat(repository.rotate("e2", "e3", TTL)).isEmpty();
        assertThat(repository.rotate("e1", "e3", TTL)).isEmpty();
    }

    @Test
    @DisplayName("세션은 로그인마다 따로라서 한 기기의 로그아웃이 다른 기기에 영향을 주지 않는다")
    void sessionsAreIndependent() {
        repository.save("phone", 1L, TTL);
        repository.save("laptop", 1L, TTL);

        repository.deleteSession("phone");

        assertThat(repository.rotate("phone", "phone2", TTL)).isEmpty();
        assertThat(repository.rotate("laptop", "laptop2", TTL)).contains(1L);
    }

    @Test
    @DisplayName("같은 토큰으로 동시에 재발급하면 하나만 성공한다")
    void concurrentRotate() throws Exception {
        repository.save("c1", 1L, TTL);
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Optional<Long>>> tasks = IntStream.range(0, 8)
                    .<Callable<Optional<Long>>>mapToObj(i -> () -> repository.rotate("c1", "c1-next-" + i, TTL))
                    .toList();
            long succeeded = executor.invokeAll(tasks).stream()
                    .map(RefreshTokenRepositoryTest::get)
                    .filter(Optional::isPresent)
                    .count();
            assertThat(succeeded).isEqualTo(1);
        } finally {
            executor.shutdown();
        }
    }

    private static Optional<Long> get(Future<Optional<Long>> future) {
        try {
            return future.get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
