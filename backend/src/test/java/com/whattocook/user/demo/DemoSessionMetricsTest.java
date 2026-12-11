package com.whattocook.user.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.whattocook.user.demo.DemoSessionRepository.SlotCounts;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class DemoSessionMetricsTest {

    private Instant now = Instant.parse("2026-12-11T00:00:00Z");

    @Test
    void reportsSnapshotUnavailableWhenSamplerStopsRefreshing() {
        DemoSessionRepository accounts = mock(DemoSessionRepository.class);
        when(accounts.countSlots()).thenReturn(new SlotCounts(3, 7, 0));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        Clock clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now; }
        };
        DemoSessionMetrics metrics = new DemoSessionMetrics(accounts, registry, clock);

        metrics.sample();
        now = now.plus(Duration.ofSeconds(30));
        assertThat(registry.get("wtc.demo.snapshot.available").gauge().value()).isEqualTo(1);
        assertThat(registry.get("wtc.demo.accounts").tag("state", "active").gauge().value()).isEqualTo(3);

        now = now.plusSeconds(1);
        assertThat(registry.get("wtc.demo.snapshot.available").gauge().value()).isZero();
        assertThat(registry.get("wtc.demo.accounts").tag("state", "active").gauge().value()).isNaN();

        metrics.sample();
        assertThat(registry.get("wtc.demo.snapshot.available").gauge().value()).isEqualTo(1);
    }
}
