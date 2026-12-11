package com.whattocook.global.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Access 토큰(JWT) 발급과 검증. subject에 userId를 담는다.
 */
@Component
public class JwtTokenProvider {

    private static final String DEMO_CLAIM = "wtc_demo";
    private static final String SESSION_CLAIM = "wtc_demo_session";

    private final SecretKey key;
    private final long accessTokenValidityMillis;

    private final boolean demo;

    public JwtTokenProvider(JwtProperties properties, Environment environment) {
        this.demo = environment.acceptsProfiles(Profiles.of("demo"));
        // 키가 256비트보다 짧으면 여기서 예외가 나서 기동에 실패한다.
        this.key = Keys.hmacShaKeyFor(properties.secret().getBytes(StandardCharsets.UTF_8));
        this.accessTokenValidityMillis = properties.accessTokenValidity().toMillis();
    }

    public String createAccessToken(Long userId) {
        return createAccessToken(userId, null);
    }

    public String createDemoAccessToken(long userId, UUID sessionId) {
        if (!demo || sessionId == null) {
            throw new IllegalArgumentException("A demo profile and session are required");
        }
        return createAccessToken(userId, sessionId);
    }

    private String createAccessToken(Long userId, UUID sessionId) {
        Date now = new Date();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim(DEMO_CLAIM, demo ? Boolean.TRUE : null)
                .claim(SESSION_CLAIM, sessionId == null ? null : sessionId.toString())
                .issuedAt(now)
                .expiration(new Date(now.getTime() + accessTokenValidityMillis))
                .signWith(key)
                .compact();
    }

    /** 서명·만료가 유효하면 userId를, 아니면 빈 값을 돌려준다. */
    public Optional<Long> parseUserId(String token) {
        return parseAccessToken(token).map(AccessToken::userId);
    }

    public Optional<AccessToken> parseAccessToken(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
            boolean environmentMatches = demo ? Boolean.TRUE.equals(claims.get(DEMO_CLAIM))
                    : !claims.containsKey(DEMO_CLAIM) && !claims.containsKey(SESSION_CLAIM);
            if (!environmentMatches) {
                return Optional.empty();
            }
            String session = claims.get(SESSION_CLAIM, String.class);
            return Optional.of(new AccessToken(Long.valueOf(claims.getSubject()),
                    session == null ? null : UUID.fromString(session)));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public record AccessToken(long userId, UUID demoSessionId) {
    }
}
