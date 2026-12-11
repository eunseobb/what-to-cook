package com.whattocook.global.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.global.security.JwtTokenProvider.AccessToken;
import com.whattocook.user.demo.DemoSessionService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/** Validates bearer tokens and holds the demo account lock across its authenticated request. */
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String DEMO_AUTH = "/api/auth/demo/";
    private static final List<SimpleGrantedAuthority> USER_AUTHORITIES =
            List.of(new SimpleGrantedAuthority("ROLE_USER"));

    private final JwtTokenProvider jwtTokenProvider;
    private final DemoSessionService demoSessions;
    private final ObjectMapper objectMapper;
    private final boolean demo;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)
                || (demo && "POST".equals(request.getMethod())
                    && (path.equals(DEMO_AUTH + "login") || path.equals(DEMO_AUTH + "refresh")))) {
            chain.doFilter(request, response);
            return;
        }

        AccessToken claims = jwtTokenProvider.parseAccessToken(header.substring(BEARER_PREFIX.length())).orElse(null);
        if (!demo) {
            if (claims != null) {
                authenticate(claims);
            }
            chain.doFilter(request, response);
            return;
        }
        if (claims == null || claims.demoSessionId() == null) {
            SecurityErrorWriter.write(response, objectMapper, ErrorCode.DEMO_SESSION_EXPIRED);
            return;
        }
        if (demoSessions == null) {
            SecurityErrorWriter.write(response, objectMapper, ErrorCode.DEMO_LOGIN_UNAVAILABLE);
            return;
        }

        var buffered = new ContentCachingResponseWrapper(response);
        try {
            boolean active = demoSessions.withActiveSession(claims.userId(), claims.demoSessionId(),
                    countsAsActivity(request, path), () -> {
                        authenticate(claims);
                        try {
                            chain.doFilter(request, buffered);
                        } catch (ServletException | IOException e) {
                            throw new RequestFailure(e);
                        }
                    });
            if (!active) {
                SecurityErrorWriter.write(response, objectMapper, ErrorCode.DEMO_SESSION_EXPIRED);
                return;
            }
        } catch (UnexpectedRollbackException e) {
            // MVC may have converted a transactional business failure into its existing error response.
            if (buffered.getStatus() < 400) {
                writeUnavailable(buffered);
            }
        } catch (DataAccessException | TransactionException e) {
            writeUnavailable(buffered);
        } catch (RequestFailure e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            throw (ServletException) e.getCause();
        }
        buffered.copyBodyToResponse();
    }

    private void writeUnavailable(ContentCachingResponseWrapper response) throws IOException {
        response.resetBuffer();
        SecurityErrorWriter.write(response, objectMapper, ErrorCode.DEMO_LOGIN_UNAVAILABLE);
    }

    private static boolean countsAsActivity(HttpServletRequest request, String path) {
        return path.startsWith("/api/") && !path.startsWith(DEMO_AUTH)
                && !path.startsWith("/api/recommendations/ai/") && !"OPTIONS".equals(request.getMethod());
    }

    private static void authenticate(AccessToken claims) {
        var authentication = new UsernamePasswordAuthenticationToken(claims.userId(), null, USER_AUTHORITIES);
        authentication.setDetails(claims.demoSessionId());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static final class RequestFailure extends RuntimeException {

        RequestFailure(Exception cause) {
            super(cause);
        }
    }
}
