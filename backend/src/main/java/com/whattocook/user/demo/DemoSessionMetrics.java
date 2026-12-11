package com.whattocook.user.demo;

import com.whattocook.global.error.ErrorCode;
import com.whattocook.user.demo.DemoSessionRepository.SlotCounts;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToLongFunction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@Profile("demo")
class DemoSessionMetrics {

    // Past this age the sampler is stuck (e.g. behind a slow job), so the counts are reported as unavailable.
    private static final Duration SNAPSHOT_MAX_AGE = Duration.ofSeconds(30);

    private final DemoSessionRepository accounts;
    private final Clock clock;
    private final AtomicReference<Snapshot> snapshot = new AtomicReference<>();
    private final Map<AllocationFailure, Counter> allocationFailures = new EnumMap<>(AllocationFailure.class);
    private final Counter expired;
    private final Counter returned;
    private final Counter resetCompleted;
    private final Counter resetFailed;
    private final Timer expiredDuration;
    private final Timer returnedDuration;

    @Autowired
    DemoSessionMetrics(DemoSessionRepository accounts, MeterRegistry registry) {
        this(accounts, registry, Clock.systemUTC());
    }

    DemoSessionMetrics(DemoSessionRepository accounts, MeterRegistry registry, Clock clock) {
        this.accounts = accounts;
        this.clock = clock;
        registerSlots(registry, "active", SlotCounts::active);
        registerSlots(registry, "available", SlotCounts::available);
        registerSlots(registry, "reset_pending", SlotCounts::resetPending);
        Gauge.builder("wtc.demo.snapshot.available", this, metrics -> metrics.freshSnapshot() == null ? 0 : 1)
                .description("Whether the demo account snapshot was collected successfully")
                .register(registry);
        for (AllocationFailure reason : AllocationFailure.values()) {
            allocationFailures.put(reason, Counter.builder("wtc.demo.allocation.failures")
                    .tag("reason", reason.label).register(registry));
        }
        expired = registry.counter("wtc.demo.sessions.expired");
        returned = registry.counter("wtc.demo.sessions.returned");
        resetCompleted = registry.counter("wtc.demo.resets", "result", "completed");
        resetFailed = registry.counter("wtc.demo.resets", "result", "failed");
        expiredDuration = sessionDuration(registry, "expired");
        returnedDuration = sessionDuration(registry, "returned");
    }

    private void registerSlots(MeterRegistry registry, String state, ToLongFunction<SlotCounts> count) {
        Gauge.builder("wtc.demo.accounts", this, metrics -> {
            SlotCounts current = metrics.freshSnapshot();
            return current == null ? Double.NaN : count.applyAsLong(current);
        }).tag("state", state).description("Number of demo accounts in each committed slot state").register(registry);
    }

    // Fixed minute buckets; past the 2-hour cap they show cleanup lag instead of collapsing into +Inf.
    private static Timer sessionDuration(MeterRegistry registry, String end) {
        return Timer.builder("wtc.demo.session.duration")
                .description("Time from demo account assignment until the slot is returned or expires")
                .tag("end", end)
                .serviceLevelObjectives(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(10),
                        Duration.ofMinutes(20), Duration.ofMinutes(30), Duration.ofMinutes(45),
                        Duration.ofMinutes(60), Duration.ofMinutes(90), Duration.ofMinutes(120),
                        Duration.ofMinutes(150), Duration.ofMinutes(180), Duration.ofMinutes(240))
                .register(registry);
    }

    @Scheduled(fixedDelayString = "${app.demo.metrics-delay:PT5S}")
    void sample() {
        try {
            snapshot.set(new Snapshot(accounts.countSlots(), clock.instant()));
        } catch (DataAccessException e) {
            snapshot.set(null);
        }
    }

    private SlotCounts freshSnapshot() {
        Snapshot current = snapshot.get();
        if (current == null || current.sampledAt().plus(SNAPSHOT_MAX_AGE).isBefore(clock.instant())) {
            return null;
        }
        return current.counts();
    }

    void allocationFailed(ErrorCode code) {
        AllocationFailure reason = switch (code) {
            case DEMO_ACCOUNTS_IN_USE -> AllocationFailure.FULL;
            case DEMO_ACCOUNTS_RESETTING -> AllocationFailure.RESET_PENDING;
            case DEMO_LOGIN_IN_PROGRESS -> AllocationFailure.DUPLICATE;
            case TOO_MANY_REQUESTS -> AllocationFailure.RATE_LIMITED;
            default -> AllocationFailure.UNAVAILABLE;
        };
        allocationFailures.get(reason).increment();
    }

    void expired(Duration sessionAge) {
        afterCommit(() -> {
            expired.increment();
            expiredDuration.record(sessionAge);
        });
    }

    void returned(Duration sessionAge) {
        afterCommit(() -> {
            returned.increment();
            returnedDuration.record(sessionAge);
        });
    }

    void resetCompleted() {
        afterCommit(resetCompleted::increment);
    }

    void resetFailed() {
        resetFailed.increment();
    }

    private static void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private record Snapshot(SlotCounts counts, Instant sampledAt) {
    }

    private enum AllocationFailure {
        FULL("full"),
        RESET_PENDING("reset_pending"),
        DUPLICATE("duplicate"),
        RATE_LIMITED("rate_limited"),
        UNAVAILABLE("unavailable");

        private final String label;

        AllocationFailure(String label) {
            this.label = label;
        }
    }
}
