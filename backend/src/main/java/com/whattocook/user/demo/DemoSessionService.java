package com.whattocook.user.demo;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.global.security.JwtTokenProvider;
import com.whattocook.user.demo.DemoSessionRepository.Account;
import com.whattocook.user.dto.TokenResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
@Profile("demo")
public class DemoSessionService implements DemoLoginSessionAllocator {

    static final Duration MAX_SESSION = Duration.ofHours(2);
    static final Duration RETRY_WINDOW = Duration.ofMinutes(1);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DemoSessionRepository accounts;
    private final DemoSessionLease lease;
    private final JwtTokenProvider jwt;
    private final ObjectProvider<DemoAccountResetter> resetters;
    private final TransactionTemplate transaction;
    private final DemoSessionMetrics metrics;

    DemoSessionService(DemoSessionRepository accounts, DemoSessionLease lease, JwtTokenProvider jwt,
                       ObjectProvider<DemoAccountResetter> resetters, PlatformTransactionManager manager,
                       DemoSessionMetrics metrics) {
        this.accounts = accounts;
        this.lease = lease;
        this.jwt = jwt;
        this.resetters = resetters;
        this.transaction = new TransactionTemplate(manager);
        this.metrics = metrics;
    }

    @Override
    public Optional<TokenResponse> allocate(UUID requestId, List<Long> randomizedUserIds) {
        if (resetters.getIfAvailable() == null) {
            throw new BusinessException(ErrorCode.DEMO_LOGIN_UNAVAILABLE);
        }

        AtomicBoolean retried = new AtomicBoolean();
        Optional<TokenResponse> result = transaction.execute(status -> {
            if (!accounts.rememberRequest(requestId)) {
                retried.set(true);
                return resume(requestId);
            }
            for (long userId : randomizedUserIds) {
                Optional<Account> candidate = accounts.tryLock(userId);
                if (candidate.isEmpty()) {
                    continue;
                }
                Account account = candidate.get();
                if (account.sessionId() != null) {
                    markExpired(account, Instant.now());
                    continue;
                }

                UUID sessionId = UUID.randomUUID();
                if (lease.claim(userId, sessionId)) {
                    String refresh = newRefreshToken();
                    accounts.activate(userId, sessionId, Instant.now().plus(MAX_SESSION), hash(refresh));
                    accounts.bindRequest(requestId, userId, sessionId);
                    return Optional.of(tokens(userId, sessionId, refresh));
                }
            }
            accounts.forgetRequest(requestId);
            return Optional.empty();
        });
        if (retried.get() && result.isEmpty()) {
            // Thrown after commit so an expiry found while resuming is kept. The key never takes a second account.
            // A distinct code from the guard's A009 tells the client this key is spent and a new one is safe.
            throw new BusinessException(ErrorCode.DEMO_LOGIN_RETRY_EXPIRED);
        }
        return result;
    }

    /**
     * A retry of a request whose response was lost gets the same session back with a new refresh token.
     * Only the hash is stored, so the previous refresh token stops working.
     */
    private Optional<TokenResponse> resume(UUID requestId) {
        return accounts.findRequestSince(requestId, Instant.now().minus(RETRY_WINDOW))
                .flatMap(request -> accounts.lock(request.userId())
                        .filter(account -> request.sessionId().equals(account.sessionId()))
                        .filter(account -> isActive(account, Instant.now())))
                .map(account -> {
                    String refresh = newRefreshToken();
                    accounts.rotateRefresh(account.userId(), hash(refresh));
                    return tokens(account.userId(), account.sessionId(), refresh);
                });
    }

    @Override
    public boolean hasPendingReset() {
        return accounts.hasPendingReset();
    }

    public TokenResponse refresh(String refreshToken) {
        try {
            Optional<TokenResponse> result = transaction.execute(status -> accounts.lockRefresh(hash(refreshToken))
                    .filter(account -> isActive(account, Instant.now()))
                    .map(account -> {
                        String replacement = newRefreshToken();
                        accounts.rotateRefresh(account.userId(), hash(replacement));
                        return tokens(account.userId(), account.sessionId(), replacement);
                    }));
            return result.orElseThrow(() -> new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN));
        } catch (DataAccessException e) {
            throw new BusinessException(ErrorCode.DEMO_LOGIN_UNAVAILABLE);
        }
    }

    /**
     * Keep the slot locked until the authenticated request finishes committing its work. Reset and
     * another session for the same account must wait, including when a lease expires mid-request.
     */
    public boolean withActiveSession(long userId, UUID sessionId, boolean activity, Runnable request) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            Account account = accounts.lock(userId).orElse(null);
            Instant now = Instant.now();
            if (account == null || !sessionId.equals(account.sessionId()) || !isActive(account, now)) {
                return false;
            }
            if (activity && !lease.touch(userId, sessionId, Duration.between(now, account.expiresAt()))) {
                accounts.markResetPending(userId);
                metrics.expired(sessionAge(account, now));
                return false;
            }
            request.run();
            return true;
        }));
    }

    public void logout(long userId, UUID sessionId) {
        try {
            transaction.executeWithoutResult(status -> accounts.lock(userId)
                    .filter(account -> sessionId.equals(account.sessionId()))
                    .filter(account -> !account.resetPending())
                    .ifPresent(account -> {
                        lease.release(userId, sessionId);
                        accounts.markResetPending(userId);
                        metrics.returned(sessionAge(account, Instant.now()));
                    }));
        } catch (DataAccessException e) {
            throw new BusinessException(ErrorCode.DEMO_LOGIN_UNAVAILABLE);
        }
    }

    @Scheduled(fixedDelayString = "${app.demo.reset-delay:PT15S}")
    void resetExpiredAccounts() {
        DemoAccountResetter resetter = resetters.getIfAvailable();
        if (resetter == null) {
            return;
        }
        for (long userId : accounts.assignedUsers()) {
            try {
                transaction.executeWithoutResult(status -> accounts.tryLock(userId)
                        .ifPresent(account -> markExpired(account, Instant.now())));
            } catch (RuntimeException e) {
                log.warn("Demo account expiry check deferred after a dependency failure");
                continue;
            }
            try {
                transaction.executeWithoutResult(status -> accounts.tryLock(userId)
                        .filter(Account::resetPending)
                        .ifPresent(account -> {
                            resetter.reset(userId);
                            accounts.free(userId);
                            metrics.resetCompleted();
                        }));
            } catch (RuntimeException e) {
                // Never put account or session identifiers, Redis commands, or reset data into logs.
                metrics.resetFailed();
                log.warn("Demo account reset deferred after a dependency failure");
            }
        }
    }

    private boolean isActive(Account account, Instant now) {
        return !account.resetPending() && !markExpired(account, now);
    }

    private boolean markExpired(Account account, Instant now) {
        if (account.sessionId() == null || account.resetPending()) {
            return false;
        }
        if (now.isBefore(account.expiresAt()) && lease.isOwner(account.userId(), account.sessionId())) {
            return false;
        }
        lease.release(account.userId(), account.sessionId());
        accounts.markResetPending(account.userId());
        metrics.expired(sessionAge(account, now));
        return true;
    }

    // Assignment time is not stored; every session starts exactly MAX_SESSION before its hard expiry.
    private static Duration sessionAge(Account account, Instant now) {
        return Duration.between(account.expiresAt().minus(MAX_SESSION), now);
    }

    private TokenResponse tokens(long userId, UUID sessionId, String refresh) {
        return new TokenResponse(jwt.createDemoAccessToken(userId, sessionId), refresh);
    }

    private static String newRefreshToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
