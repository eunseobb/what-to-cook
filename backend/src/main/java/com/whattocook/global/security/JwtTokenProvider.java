package com.whattocook.global.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Optional;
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
        Date now = new Date();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim(DEMO_CLAIM, demo ? Boolean.TRUE : null)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + accessTokenValidityMillis))
                .signWith(key)
                .compact();
    }

    /** 서명·만료가 유효하면 userId를, 아니면 빈 값을 돌려준다. */
    public Optional<Long> parseUserId(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
            boolean environmentMatches = demo ? Boolean.TRUE.equals(claims.get(DEMO_CLAIM))
                    : !claims.containsKey(DEMO_CLAIM);
            return environmentMatches ? Optional.of(Long.valueOf(claims.getSubject())) : Optional.empty();
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
