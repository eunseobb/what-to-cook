package com.whattocook.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class JwtTokenProviderTest {

    private static final String SECRET = "test-only-jwt-secret-0123456789-abcdefghij";

    private final JwtTokenProvider provider = providerWith(SECRET, Duration.ofMinutes(30));

    @Test
    @DisplayName("발급한 Access 토큰에서 userId를 꺼낸다")
    void roundTrip() {
        String token = provider.createAccessToken(42L);

        assertThat(provider.parseUserId(token)).contains(42L);
    }

    @Test
    @DisplayName("만료된 토큰은 거부한다")
    void expired() {
        String token = providerWith(SECRET, Duration.ofSeconds(-1)).createAccessToken(42L);

        assertThat(provider.parseUserId(token)).isEmpty();
    }

    @Test
    @DisplayName("다른 키로 서명한 토큰은 거부한다")
    void wrongSignature() {
        String token = providerWith("another-secret-key-for-testing-0123456789", Duration.ofMinutes(30))
                .createAccessToken(42L);

        assertThat(provider.parseUserId(token)).isEmpty();
    }

    @Test
    @DisplayName("형식이 깨진 토큰은 거부한다")
    void malformed() {
        assertThat(provider.parseUserId("not-a-jwt")).isEmpty();
        assertThat(provider.parseUserId("")).isEmpty();
    }

    @Test
    @DisplayName("서명 키를 잘못 공유해도 demo와 일반 토큰은 교차 인증되지 않는다")
    void rejectCrossEnvironmentTokens() {
        MockEnvironment demoEnvironment = new MockEnvironment();
        demoEnvironment.setActiveProfiles("demo");
        JwtTokenProvider demo = new JwtTokenProvider(
                new JwtProperties(SECRET, Duration.ofMinutes(30), Duration.ofDays(14)), demoEnvironment);

        String demoToken = demo.createAccessToken(42L);
        assertThat(demo.parseUserId(demoToken)).contains(42L);
        assertThat(provider.parseUserId(demoToken)).isEmpty();
        assertThat(demo.parseUserId(provider.createAccessToken(42L))).isEmpty();
    }

    private static JwtTokenProvider providerWith(String secret, Duration accessValidity) {
        return new JwtTokenProvider(new JwtProperties(secret, accessValidity, Duration.ofDays(14)), new MockEnvironment());
    }
}
