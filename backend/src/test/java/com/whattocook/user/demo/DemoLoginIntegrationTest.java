package com.whattocook.user.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.global.security.JwtProperties;
import com.whattocook.global.security.JwtTokenProvider;
import com.whattocook.global.security.JwtTokenProvider.AccessToken;
import com.whattocook.user.dto.TokenResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.LongStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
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
    private static DriverManagerDataSource demoDataSource;
    private static final long FIRST_USER = 1;
    private static final List<Long> USER_IDS = LongStream.rangeClosed(1, 10).boxed().toList();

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
        demoDataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=demo",
                POSTGRES.getUsername(), POSTGRES.getPassword());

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
        jdbc.sql("TRUNCATE demo.demo_login_request").update();
        jdbc.sql("""
                UPDATE demo.demo_account SET session_id = NULL, hard_expires_at = NULL,
                    refresh_hash = NULL, reset_pending = FALSE
                """).update();
        redis.delete(USER_IDS.stream().map(DemoLoginIntegrationTest::leaseKey).toList());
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

    @Test
    void elevenConcurrentLoginsIssueTenDifferentAccountsAndRejectADuplicateRequest() throws Exception {
        DemoSessionService sessions = sessions(userId -> { });
        var beans = new StaticListableBeanFactory();
        beans.addBean("sessions", sessions);
        var login = new DemoLoginService(JdbcClient.create(demoDataSource), guard,
                beans.getBeanProvider(DemoLoginSessionAllocator.class));
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(11);
        List<Future<Optional<TokenResponse>>> attempts = new ArrayList<>();
        List<UUID> requests = new ArrayList<>();
        try {
            for (int i = 0; i < 11; i++) {
                UUID requestId = UUID.randomUUID();
                requests.add(requestId);
                attempts.add(executor.submit(() -> {
                    await(start);
                    try {
                        return Optional.of(login.login(requestId));
                    } catch (BusinessException e) {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DEMO_ACCOUNTS_IN_USE);
                        return Optional.empty();
                    }
                }));
            }
            start.countDown();
            List<Long> ids = new ArrayList<>();
            UUID seenRequest = null;
            for (int i = 0; i < attempts.size(); i++) {
                Optional<TokenResponse> token = attempts.get(i).get(10, TimeUnit.SECONDS);
                if (token.isPresent()) {
                    ids.add(claims(token.get()).userId());
                    seenRequest = requests.get(i);
                }
            }
            assertThat(ids).containsExactlyInAnyOrderElementsOf(USER_IDS);
            UUID used = seenRequest;
            assertThatExceptionOfType(BusinessException.class)
                    .isThrownBy(() -> sessions.allocate(used, USER_IDS))
                    .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DEMO_LOGIN_IN_PROGRESS));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rotatesRefreshAndRejectsBothTokensFromReturnedSessionAfterReassignment() {
        DemoSessionService sessions = sessions(userId -> { });
        TokenResponse issued = allocateFirst(sessions);
        AccessToken old = claims(issued);
        TokenResponse rotated = sessions.refresh(issued.refreshToken());
        assertThat(claims(rotated)).isEqualTo(old);
        assertInvalidRefresh(sessions, issued);

        sessions.logout(old.userId(), old.demoSessionId());
        assertThat(sessions.withActiveSession(old.userId(), old.demoSessionId(), true, () -> {
            throw new AssertionError("returned session was used");
        })).isFalse();
        assertInvalidRefresh(sessions, rotated);
        assertThat(sessions.allocate(UUID.randomUUID(), List.of(FIRST_USER))).isEmpty();
        assertThat(sessions.hasPendingReset()).isTrue();

        sessions.resetExpiredAccounts();
        AccessToken current = claims(allocateFirst(sessions));
        assertThat(current.userId()).isEqualTo(old.userId());
        assertThat(current.demoSessionId()).isNotEqualTo(old.demoSessionId());
        sessions.logout(old.userId(), old.demoSessionId());
        assertThat(sessions.withActiveSession(current.userId(), current.demoSessionId(), true, () -> { })).isTrue();
        assertThat(sessions.withActiveSession(old.userId(), old.demoSessionId(), true, () -> { })).isFalse();
    }

    @Test
    void passiveRequestsAndRefreshDoNotExtendALeaseAndActivityRespectsHardExpiry() {
        DemoSessionService sessions = sessions(userId -> { });
        TokenResponse issued = allocateFirst(sessions);
        AccessToken token = claims(issued);
        String key = leaseKey(token.userId());
        redis.expire(key, Duration.ofSeconds(60));
        assertThat(sessions.withActiveSession(token.userId(), token.demoSessionId(), false, () -> { })).isTrue();
        sessions.refresh(issued.refreshToken());
        assertThat(redis.getExpire(key)).isBetween(1L, 60L);

        jdbc.sql("UPDATE demo.demo_account SET hard_expires_at = now() + interval '90 seconds' WHERE session_id IS NOT NULL")
                .update();
        assertThat(sessions.withActiveSession(token.userId(), token.demoSessionId(), true, () -> { })).isTrue();
        assertThat(redis.getExpire(key)).isBetween(61L, 90L);
        jdbc.sql("UPDATE demo.demo_account SET hard_expires_at = now() - interval '1 second' WHERE session_id IS NOT NULL")
                .update();
        assertThat(sessions.withActiveSession(token.userId(), token.demoSessionId(), true, () -> { })).isFalse();
        assertThat(sessions.hasPendingReset()).isTrue();
    }

    @Test
    void redisLeaseLossQuarantinesTheAccountUntilAResetSucceedsEvenAfterRestart() {
        var failReset = new AtomicBoolean(true);
        DemoAccountResetter resetter = userId -> {
            if (failReset.get()) {
                throw new IllegalStateException("test reset error");
            }
        };
        DemoSessionService sessions = sessions(resetter);
        TokenResponse issued = allocateFirst(sessions);
        AccessToken old = claims(issued);
        redis.delete(leaseKey(old.userId()));

        DemoSessionService restarted = sessions(resetter);
        assertInvalidRefresh(restarted, issued);
        restarted.resetExpiredAccounts();
        assertThat(restarted.allocate(UUID.randomUUID(), List.of(FIRST_USER))).isEmpty();
        assertThat(restarted.hasPendingReset()).isTrue();

        failReset.set(false);
        restarted.resetExpiredAccounts();
        assertThat(claims(allocateFirst(restarted)).demoSessionId()).isNotEqualTo(old.demoSessionId());
    }

    @Test
    void resetAndReassignmentWaitForAnAuthenticatedRequestInFlightWhenItsLeaseExpires() throws Exception {
        var resetRan = new AtomicBoolean(false);
        DemoSessionService sessions = sessions(userId -> resetRan.set(true));
        AccessToken old = claims(allocateFirst(sessions));
        var entered = new CountDownLatch(1);
        var continueRequest = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> inFlight = executor.submit(() -> sessions.withActiveSession(old.userId(),
                    old.demoSessionId(), false, () -> {
                        entered.countDown();
                        await(continueRequest);
                    }));
            await(entered);
            redis.delete(leaseKey(old.userId()));
            sessions.resetExpiredAccounts();
            assertThat(resetRan).isFalse();
            assertThat(sessions.allocate(UUID.randomUUID(), List.of(FIRST_USER))).isEmpty();
            continueRequest.countDown();
            assertThat(inFlight.get(5, TimeUnit.SECONDS)).isTrue();
            sessions.resetExpiredAccounts();
            assertThat(resetRan).isTrue();
            assertThat(claims(allocateFirst(sessions)).demoSessionId()).isNotEqualTo(old.demoSessionId());
        } finally {
            continueRequest.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void refusesToIssueTokensWithoutAResetImplementation() {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> allocateFirst(sessions(null)))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DEMO_LOGIN_UNAVAILABLE));
    }

    private static DemoSessionService sessions(DemoAccountResetter resetter) {
        var beans = new StaticListableBeanFactory();
        if (resetter != null) {
            beans.addBean("resetter", resetter);
        }
        return new DemoSessionService(new DemoSessionRepository(JdbcClient.create(demoDataSource)),
                new DemoSessionLease(redis), jwt(), beans.getBeanProvider(DemoAccountResetter.class),
                new DataSourceTransactionManager(demoDataSource));
    }

    private static JwtTokenProvider jwt() {
        var environment = new StandardEnvironment();
        environment.setActiveProfiles("demo");
        return new JwtTokenProvider(new JwtProperties("test-session-secret-0123456789-abcdefghij",
                Duration.ofMinutes(30), Duration.ofDays(14)), environment);
    }

    private static TokenResponse allocateFirst(DemoSessionService sessions) {
        return sessions.allocate(UUID.randomUUID(), List.of(FIRST_USER)).orElseThrow();
    }

    private static AccessToken claims(TokenResponse response) {
        return jwt().parseAccessToken(response.accessToken()).orElseThrow();
    }

    private static String leaseKey(long userId) {
        return "demo:session:lease:" + userId;
    }

    private static void assertInvalidRefresh(DemoSessionService sessions, TokenResponse response) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> sessions.refresh(response.refreshToken()))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for concurrent request");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
