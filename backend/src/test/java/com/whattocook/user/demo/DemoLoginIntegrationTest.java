package com.whattocook.user.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.whattocook.ai.service.AiRateLimiter;
import com.whattocook.global.config.StorageProperties;
import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.global.security.JwtProperties;
import com.whattocook.global.security.JwtTokenProvider;
import com.whattocook.global.security.JwtTokenProvider.AccessToken;
import com.whattocook.ingredient.service.IngredientRequestRateLimiter;
import com.whattocook.user.dto.TokenResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.unit.DataSize;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.paginators.ListObjectsV2Iterable;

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
    private SimpleMeterRegistry meterRegistry;
    private DemoSessionMetrics metrics;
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
        meterRegistry = new SimpleMeterRegistry();
        metrics = new DemoSessionMetrics(new DemoSessionRepository(JdbcClient.create(demoDataSource)), meterRegistry);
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
                beans.getBeanProvider(DemoLoginSessionAllocator.class), metrics);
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
                beans.getBeanProvider(DemoLoginSessionAllocator.class), metrics);
        for (int i = 0; i < 4; i++) {
            assertThat(demoLogin.login(UUID.randomUUID())).isEqualTo(tokens);
        }
        assertThat(candidateOrders).allSatisfy(candidates -> assertThat(candidates)
                .containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, 10).boxed().toList()));
        assertThat(candidateOrders.stream().distinct()).hasSizeGreaterThan(1);

        var emptyBeans = new StaticListableBeanFactory();
        emptyBeans.addBean("allocator", (DemoLoginSessionAllocator) (requestId, candidates) -> Optional.empty());
        var occupied = new DemoLoginService(JdbcClient.create(demoDataSource), guard,
                emptyBeans.getBeanProvider(DemoLoginSessionAllocator.class), metrics);
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> occupied.login(UUID.randomUUID()))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DEMO_ACCOUNTS_IN_USE));
    }

    @Test
    void elevenConcurrentLoginsIssueTenDifferentAccountsAndResumeARetriedRequest() throws Exception {
        DemoSessionService sessions = sessions(dataResetter(mock(S3Client.class)));
        var beans = new StaticListableBeanFactory();
        beans.addBean("sessions", sessions);
        var login = new DemoLoginService(JdbcClient.create(demoDataSource), guard,
                beans.getBeanProvider(DemoLoginSessionAllocator.class), metrics);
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
            AccessToken seen = null;
            for (int i = 0; i < attempts.size(); i++) {
                Optional<TokenResponse> token = attempts.get(i).get(10, TimeUnit.SECONDS);
                if (token.isPresent()) {
                    ids.add(claims(token.get()).userId());
                    seenRequest = requests.get(i);
                    seen = claims(token.get());
                }
            }
            assertThat(ids).containsExactlyInAnyOrderElementsOf(USER_IDS);
            metrics.sample();
            assertSlotCount("active", 10);
            assertSlotCount("available", 0);
            assertSlotCount("reset_pending", 0);
            assertThat(meterRegistry.get("wtc.demo.allocation.failures").tag("reason", "full").counter().count())
                    .isEqualTo(1);
            // Even with every account taken, a retry of a successful request gets its own session back.
            assertThat(claims(sessions.allocate(seenRequest, USER_IDS).orElseThrow())).isEqualTo(seen);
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

        // A session assigned 10 minutes ago ends 110 minutes before the 2-hour hard expiry.
        jdbc.sql("UPDATE demo.demo_account SET hard_expires_at = now() + interval '110 minutes' WHERE session_id IS NOT NULL")
                .update();
        sessions.logout(old.userId(), old.demoSessionId());
        var returnedDuration = meterRegistry.get("wtc.demo.session.duration").tag("end", "returned").timer();
        assertThat(returnedDuration.count()).isEqualTo(1);
        assertThat(returnedDuration.totalTime(TimeUnit.SECONDS)).isBetween(595.0, 620.0);
        assertThat(sessions.withActiveSession(old.userId(), old.demoSessionId(), true, () -> {
            throw new AssertionError("returned session was used");
        })).isFalse();
        assertInvalidRefresh(sessions, rotated);
        assertThat(sessions.allocate(UUID.randomUUID(), List.of(FIRST_USER))).isEmpty();
        assertThat(sessions.hasPendingReset()).isTrue();

        metrics.sample();
        assertSlotCount("reset_pending", 1);
        assertThat(meterRegistry.get("wtc.demo.sessions.returned").counter().count()).isEqualTo(1);

        sessions.resetExpiredAccounts();
        metrics.sample();
        assertSlotCount("reset_pending", 0);
        assertSlotCount("available", 10);
        assertThat(meterRegistry.get("wtc.demo.resets").tag("result", "completed").counter().count()).isEqualTo(1);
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
        assertThat(meterRegistry.get("wtc.demo.sessions.expired").counter().count()).isEqualTo(1);
        assertThat(meterRegistry.get("wtc.demo.session.duration").tag("end", "expired").timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get("wtc.demo.resets").tag("result", "failed").counter().count()).isEqualTo(1);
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
    void quarantinesOnStorageFailureAndRemovesSessionDataBeforeReassignment() {
        JdbcClient demoJdbc = JdbcClient.create(demoDataSource);
        S3Client storage = mock(S3Client.class);
        ListObjectsV2Iterable emptyBucket = mock(ListObjectsV2Iterable.class);
        when(emptyBucket.iterator()).thenAnswer(call -> List.of().iterator());
        when(storage.listObjectsV2Paginator(any(ListObjectsV2Request.class)))
                .thenThrow(new IllegalStateException("storage unavailable"))
                .thenReturn(emptyBucket);
        DemoAccountDataResetter resetter = dataResetter(storage);
        DemoSessionService sessions = sessions(resetter);
        AccessToken old = claims(allocateFirst(sessions));
        UUID ticket = UUID.randomUUID();
        long seedRecipe = demoJdbc.sql("""
                INSERT INTO recipe (source, title, difficulty, cook_time_minutes, servings, like_count, status,
                    created_at, updated_at) VALUES ('COMMUNITY', '공통 시드', 'EASY', 1, 1, 2, 'PUBLISHED', now(), now())
                RETURNING id
                """).query(Long.class).single();
        long ownedRecipe = demoJdbc.sql("""
                INSERT INTO recipe (author_id, source, title, difficulty, cook_time_minutes, servings,
                    status, created_at, updated_at)
                VALUES (1, 'COMMUNITY', '이전 사용자 레시피', 'EASY', 1, 1, 'PUBLISHED', now(), now())
                RETURNING id
                """).query(Long.class).single();
        demoJdbc.sql("""
                INSERT INTO recipe_like (user_id, recipe_id, created_at, updated_at)
                VALUES (1, :seedRecipe, now(), now()), (2, :seedRecipe, now(), now())
                """).param("seedRecipe", seedRecipe).update();
        long parent = demoJdbc.sql("""
                INSERT INTO comment (recipe_id, user_id, content, created_at, updated_at)
                VALUES (:seedRecipe, 1, '이전 사용자 댓글', now(), now()) RETURNING id
                """).param("seedRecipe", seedRecipe).query(Long.class).single();
        long otherReply = demoJdbc.sql("""
                INSERT INTO comment (recipe_id, user_id, parent_id, content, created_at, updated_at)
                VALUES (:seedRecipe, 2, :parent, '다른 사용자 댓글', now(), now()) RETURNING id
                """).param("seedRecipe", seedRecipe).param("parent", parent).query(Long.class).single();
        demoJdbc.sql("""
                INSERT INTO demo_upload_ticket VALUES (:ticket, 1, :sessionId, 'recipes/1/old.png', 'image/png',
                    10, now() + interval '5 minutes')
                """).param("ticket", ticket).param("sessionId", old.demoSessionId()).update();
        demoJdbc.sql("""
                INSERT INTO user_preference_tag (user_id, tag_id, weight, created_at, updated_at)
                VALUES (1, 1, 1, now(), now()), (2, 1, 1, now(), now())
                """).update();
        demoJdbc.sql("""
                INSERT INTO ingredient_request (user_id, name, normalized_name, created_at)
                VALUES (1, '고수', '고수', now()), (2, '고수', '고수', now())
                """).update();

        sessions.logout(old.userId(), old.demoSessionId());
        sessions.resetExpiredAccounts();
        assertThat(sessions.hasPendingReset()).isTrue();
        assertThat(demoJdbc.sql("SELECT id FROM recipe WHERE id = :id").param("id", ownedRecipe)
                .query(Long.class).optional()).contains(ownedRecipe);
        assertThat(sessions.allocate(UUID.randomUUID(), List.of(FIRST_USER))).isEmpty();

        // Similar to a restart, the new service instance sees the same durable pending account.
        DemoSessionService restarted = sessions(resetter);
        restarted.resetExpiredAccounts();
        restarted.resetExpiredAccounts();
        AccessToken current = claims(allocateFirst(restarted));
        assertThat(current.demoSessionId()).isNotEqualTo(old.demoSessionId());
        assertThat(demoJdbc.sql("SELECT id FROM recipe WHERE id = :id").param("id", ownedRecipe)
                .query(Long.class).optional()).isEmpty();
        assertThat(demoJdbc.sql("SELECT like_count FROM recipe WHERE id = :id").param("id", seedRecipe)
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(demoJdbc.sql("SELECT id FROM comment WHERE id = :id AND parent_id IS NULL")
                .param("id", otherReply).query(Long.class).single()).isEqualTo(otherReply);
        assertThat(demoJdbc.sql("SELECT user_id FROM user_preference_tag ORDER BY user_id")
                .query(Long.class).list()).containsExactly(2L);
        assertThat(demoJdbc.sql("SELECT user_id FROM ingredient_request ORDER BY user_id")
                .query(Long.class).list()).containsExactly(2L);
        var uploads = new DemoImageUploadService(demoJdbc, restarted, storage, storageProperties());
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> uploads.upload(ticket, new MockHttpServletRequest()))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private static DemoAccountDataResetter dataResetter(S3Client storage) {
        return new DemoAccountDataResetter(JdbcClient.create(demoDataSource), storage, storageProperties(),
                new AiRateLimiter(redis, null), new IngredientRequestRateLimiter(redis, null));
    }

    private static StorageProperties storageProperties() {
        return new StorageProperties(null, "us-east-1", "whattocook-demo-images", null, null,
                "http://localhost/images", Duration.ofMinutes(5), DataSize.ofMegabytes(5));
    }

    @Test
    void refusesToIssueTokensWithoutAResetImplementation() {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> allocateFirst(sessions(null)))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DEMO_LOGIN_UNAVAILABLE));
    }

    private DemoSessionService sessions(DemoAccountResetter resetter) {
        var beans = new StaticListableBeanFactory();
        if (resetter != null) {
            beans.addBean("resetter", resetter);
        }
        return new DemoSessionService(new DemoSessionRepository(JdbcClient.create(demoDataSource)),
                new DemoSessionLease(redis), jwt(), beans.getBeanProvider(DemoAccountResetter.class),
                new DataSourceTransactionManager(demoDataSource), metrics);
    }

    private void assertSlotCount(String state, int count) {
        assertThat(meterRegistry.get("wtc.demo.accounts").tag("state", state).gauge().value()).isEqualTo(count);
        assertThat(meterRegistry.getMeters()).allSatisfy(meter -> {
            assertThat(meter.getId().getName()).startsWith("wtc.demo.");
            assertThat(meter.getId().getTags()).allSatisfy(tag -> {
                if (tag.getKey().equals("le")) { // fixed histogram bucket bound, never user data
                    assertThat(tag.getValue()).matches("[0-9.]+");
                    return;
                }
                assertThat(tag.getKey()).isIn("state", "reason", "result", "end");
                assertThat(tag.getValue()).isIn("active", "available", "reset_pending", "full", "duplicate",
                        "rate_limited", "unavailable", "completed", "failed", "expired", "returned");
            });
        });
    }

    private static JwtTokenProvider jwt() {
        var environment = new StandardEnvironment();
        environment.setActiveProfiles("demo");
        return new JwtTokenProvider(new JwtProperties("test-session-secret-0123456789-abcdefghij",
                Duration.ofMinutes(30), Duration.ofDays(14)), environment);
    }

    @Test
    void retryWithTheSameKeyResumesTheSameSessionOnlyWhileItIsRecentAndActive() {
        DemoSessionService sessions = sessions(userId -> { });
        UUID requestId = UUID.randomUUID();
        TokenResponse lost = sessions.allocate(requestId, List.of(FIRST_USER)).orElseThrow();
        TokenResponse resumed = sessions.allocate(requestId, USER_IDS).orElseThrow();
        assertThat(claims(resumed)).isEqualTo(claims(lost));
        assertInvalidRefresh(sessions, lost);
        assertThat(claims(sessions.refresh(resumed.refreshToken()))).isEqualTo(claims(lost));
        assertThat(jdbc.sql("SELECT count(*) FROM demo.demo_account WHERE session_id IS NOT NULL")
                .query(Long.class).single()).isEqualTo(1);

        jdbc.sql("UPDATE demo.demo_login_request SET created_at = now() - interval '2 minutes'").update();
        assertRetryRejected(sessions, requestId);

        UUID returned = UUID.randomUUID();
        AccessToken token = claims(sessions.allocate(returned, List.of(2L)).orElseThrow());
        sessions.logout(token.userId(), token.demoSessionId());
        assertRetryRejected(sessions, returned);
    }

    @Test
    void retryBlockedByTheDuplicateGuardCanResumeWithTheSameKeyAfterward() {
        var beans = new StaticListableBeanFactory();
        beans.addBean("sessions", sessions(userId -> { }));
        var login = new DemoLoginService(JdbcClient.create(demoDataSource), guard,
                beans.getBeanProvider(DemoLoginSessionAllocator.class), metrics);
        UUID requestId = UUID.randomUUID();
        TokenResponse lost = login.login(requestId);

        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> login.login(requestId))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DEMO_LOGIN_IN_PROGRESS));
        redis.delete("demo:login:request:" + requestId);
        assertThat(claims(login.login(requestId))).isEqualTo(claims(lost));
        assertThat(jdbc.sql("SELECT count(*) FROM demo.demo_account WHERE session_id IS NOT NULL")
                .query(Long.class).single()).isEqualTo(1);
    }

    private static void assertRetryRejected(DemoSessionService sessions, UUID requestId) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> sessions.allocate(requestId, USER_IDS))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DEMO_LOGIN_RETRY_EXPIRED));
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
