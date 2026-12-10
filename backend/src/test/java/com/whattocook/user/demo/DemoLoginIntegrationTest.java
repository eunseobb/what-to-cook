package com.whattocook.user.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.user.dto.TokenResponse;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.LongStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers(disabledWithoutDocker = true)
class DemoLoginIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    @Container
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    private static JdbcClient jdbc;
    private static LettuceConnectionFactory redisFactory;
    private static StringRedisTemplate redis;
    private static DemoLoginRequestGuard guard;
    private static Flyway demoFlyway;

    @BeforeAll
    static void setup() {
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword());
        jdbc = JdbcClient.create(dataSource);
        Flyway.configure().dataSource(dataSource).schemas("standard").locations("classpath:db/migration")
                .load().migrate();
        demoFlyway = Flyway.configure().dataSource(dataSource).schemas("demo")
                .locations("classpath:db/migration", "classpath:db/demo").load();
        demoFlyway.migrate();

        redisFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        redisFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(redisFactory);
        guard = new DemoLoginRequestGuard(redis);
    }

    @AfterAll
    static void cleanup() {
        if (redisFactory != null) {
            redisFactory.destroy();
        }
    }

    @BeforeEach
    void resetRateLimit() {
        redis.delete("demo:login:rate");
    }

    @Test
    void seedsExactlyTenPasswordlessUsersAndDoesNotSeedOtherProfiles() {
        assertThat(demoFlyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM standard.users").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT slot FROM demo.demo_account ORDER BY slot").query(Long.class).list())
                .containsExactlyElementsOf(LongStream.rangeClosed(1, 10).boxed().toList());
        assertThat(jdbc.sql("""
                SELECT count(*) FROM demo.users
                WHERE password IS NULL AND email LIKE '%@example.invalid'
                """).query(Long.class).single()).isEqualTo(10);
    }

    @Test
    void blocksDuplicateRequestsAndRequestsBeyondTheSharedLimit() {
        UUID requestId = UUID.randomUUID();
        guard.check(requestId);
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> guard.check(requestId))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DEMO_LOGIN_IN_PROGRESS));

        for (int i = 0; i < 58; i++) {
            guard.check(UUID.randomUUID());
        }
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> guard.check(UUID.randomUUID()))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
    }

    @Test
    void refusesLoginWithoutAllocatorAndPassesAllAccountsToTheConfiguredAllocator() {
        var demoDataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=demo",
                POSTGRES.getUsername(), POSTGRES.getPassword());
        var beans = new StaticListableBeanFactory();
        var login = new DemoLoginService(JdbcClient.create(demoDataSource), guard,
                beans.getBeanProvider(DemoLoginSessionAllocator.class));
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> login.login(UUID.randomUUID()))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DEMO_LOGIN_UNAVAILABLE));
        assertThat(redis.hasKey("demo:login:rate")).isFalse();

        var candidateOrders = new ArrayList<java.util.List<Long>>();
        var tokens = new TokenResponse("access", "refresh");
        beans.addBean("allocator", (DemoLoginSessionAllocator) (requestId, candidates) -> {
            candidateOrders.add(candidates);
            return Optional.of(tokens);
        });

        var demoLogin = new DemoLoginService(JdbcClient.create(demoDataSource), guard,
                beans.getBeanProvider(DemoLoginSessionAllocator.class));
        for (int i = 0; i < 4; i++) {
            assertThat(demoLogin.login(UUID.randomUUID())).isEqualTo(tokens);
        }
        assertThat(candidateOrders).allSatisfy(candidates -> assertThat(candidates)
                .containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, 10).boxed().toList()));
        assertThat(candidateOrders.stream().distinct()).hasSizeGreaterThan(1);

        var emptyBeans = new StaticListableBeanFactory();
        emptyBeans.addBean("allocator", (DemoLoginSessionAllocator) (requestId, candidates) -> Optional.empty());
        var occupied = new DemoLoginService(JdbcClient.create(demoDataSource), guard,
                emptyBeans.getBeanProvider(DemoLoginSessionAllocator.class));
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> occupied.login(UUID.randomUUID()))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DEMO_ACCOUNTS_IN_USE));
    }
}
