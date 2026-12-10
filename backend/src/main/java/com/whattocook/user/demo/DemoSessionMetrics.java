package com.whattocook.user.demo;

import com.whattocook.global.error.ErrorCode;
import com.whattocook.user.demo.DemoSessionRepository.SlotCounts;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToLongFunction;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@Profile("demo")
class DemoSessionMetrics {

    private final DemoSessionRepository accounts;
    private final AtomicReference<SlotCounts> snapshot = new AtomicReference<>();
    private final Map<AllocationFailure, Counter> allocationFailures = new EnumMap<>(AllocationFailure.class);
    private final Counter expired;
    private final Counter returned;
    private final Counter resetCompleted;
    private final Counter resetFailed;

    DemoSessionMetrics(DemoSessionRepository accounts, MeterRegistry registry) {
        this.accounts = accounts;
        registerSlots(registry, "active", SlotCounts::active);
        registerSlots(registry, "available", SlotCounts::available);
        registerSlots(registry, "reset_pending", SlotCounts::resetPending);
        Gauge.builder("wtc.demo.snapshot.available", snapshot, source -> source.get() == null ? 0 : 1)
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
    }

    private void registerSlots(MeterRegistry registry, String state, ToLongFunction<SlotCounts> count) {
        Gauge.builder("wtc.demo.accounts", snapshot, source -> {
            SlotCounts current = source.get();
            return current == null ? Double.NaN : count.applyAsLong(current);
        }).tag("state", state).description("Number of demo accounts in each committed slot state").register(registry);
    }

    @Scheduled(fixedDelayString = "${app.demo.metrics-delay:PT5S}")
    void sample() {
        try {
            snapshot.set(accounts.countSlots());
        } catch (DataAccessException e) {
            snapshot.set(null);
        }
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

    void expired() {
        incrementAfterCommit(expired);
    }

    void returned() {
        incrementAfterCommit(returned);
    }

    void resetCompleted() {
        incrementAfterCommit(resetCompleted);
    }

    void resetFailed() {
        resetFailed.increment();
    }

    private static void incrementAfterCommit(Counter counter) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                counter.increment();
            }
        });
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
