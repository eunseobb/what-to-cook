package com.whattocook.user.demo;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("demo")
@RequiredArgsConstructor
class DemoSessionRepository {

    private final JdbcClient jdbc;

    Optional<Account> lock(long userId) {
        return lockBy("user_id", userId, "FOR UPDATE");
    }

    Optional<Account> tryLock(long userId) {
        return lockBy("user_id", userId, "FOR UPDATE SKIP LOCKED");
    }

    Optional<Account> lockRefresh(String refreshHash) {
        return lockBy("refresh_hash", refreshHash, "FOR UPDATE");
    }

    private Optional<Account> lockBy(String column, Object value, String lockClause) {
        return jdbc.sql("""
                SELECT user_id, session_id, hard_expires_at, reset_pending
                FROM demo_account WHERE %s = :value %s
                """.formatted(column, lockClause)).param("value", value).query((rs, row) -> {
            OffsetDateTime expiry = rs.getObject("hard_expires_at", OffsetDateTime.class);
            return new Account(rs.getLong("user_id"), rs.getObject("session_id", UUID.class),
                    expiry == null ? null : expiry.toInstant(), rs.getBoolean("reset_pending"));
        }).optional();
    }

    boolean rememberRequest(UUID requestId) {
        return jdbc.sql("INSERT INTO demo_login_request (request_id) VALUES (:id) ON CONFLICT DO NOTHING")
                .param("id", requestId).update() == 1;
    }

    void bindRequest(UUID requestId, long userId, UUID sessionId) {
        jdbc.sql("UPDATE demo_login_request SET user_id = :userId, session_id = :sessionId WHERE request_id = :id")
                .param("id", requestId).param("userId", userId).param("sessionId", sessionId).update();
    }

    Optional<RequestSession> findRequestSince(UUID requestId, Instant since) {
        return jdbc.sql("""
                SELECT user_id, session_id FROM demo_login_request
                WHERE request_id = :id AND session_id IS NOT NULL AND created_at > :since
                """).param("id", requestId).param("since", since.atOffset(ZoneOffset.UTC))
                .query((rs, row) -> new RequestSession(rs.getLong("user_id"), rs.getObject("session_id", UUID.class)))
                .optional();
    }

    void activate(long userId, UUID sessionId, Instant expiresAt, String refreshHash) {
        jdbc.sql("""
                UPDATE demo_account SET session_id = :sessionId, hard_expires_at = :expiresAt, refresh_hash = :hash
                WHERE user_id = :userId
                """).param("userId", userId).param("sessionId", sessionId)
                .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC)).param("hash", refreshHash).update();
    }

    void rotateRefresh(long userId, String refreshHash) {
        jdbc.sql("UPDATE demo_account SET refresh_hash = :hash WHERE user_id = :userId")
                .param("userId", userId).param("hash", refreshHash).update();
    }

    void markResetPending(long userId) {
        jdbc.sql("UPDATE demo_account SET reset_pending = TRUE, refresh_hash = NULL WHERE user_id = :userId")
                .param("userId", userId).update();
    }

    void free(long userId) {
        jdbc.sql("""
                UPDATE demo_account SET session_id = NULL, hard_expires_at = NULL, reset_pending = FALSE
                WHERE user_id = :userId
                """).param("userId", userId).update();
    }

    List<Long> assignedUsers() {
        return jdbc.sql("SELECT user_id FROM demo_account WHERE session_id IS NOT NULL")
                .query(Long.class).list();
    }

    SlotCounts countSlots() {
        return jdbc.sql("""
                SELECT COUNT(*) FILTER (WHERE session_id IS NOT NULL AND NOT reset_pending) AS active,
                       COUNT(*) FILTER (WHERE session_id IS NULL) AS available,
                       COUNT(*) FILTER (WHERE reset_pending) AS reset_pending
                FROM demo_account
                """).query((rs, row) -> new SlotCounts(rs.getLong("active"), rs.getLong("available"),
                        rs.getLong("reset_pending"))).single();
    }

    boolean hasPendingReset() {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM demo_account WHERE reset_pending)")
                .query(Boolean.class).single();
    }

    void forgetRequest(UUID requestId) {
        jdbc.sql("DELETE FROM demo_login_request WHERE request_id = :id").param("id", requestId).update();
    }

    record SlotCounts(long active, long available, long resetPending) {
    }

    record Account(long userId, UUID sessionId, Instant expiresAt, boolean resetPending) {
    }

    record RequestSession(long userId, UUID sessionId) {
    }
}
