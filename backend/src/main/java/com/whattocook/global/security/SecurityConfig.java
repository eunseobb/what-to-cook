package com.whattocook.global.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.whattocook.global.config.CorsProperties;
import com.whattocook.user.demo.DemoSessionService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * 토큰 기반(Stateless) 보안 설정. 쿠키·세션을 쓰지 않는다.
 */
@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String[] PUBLIC_PATHS = {
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/v3/api-docs/**",
            "/actuator/health/**",
            "/actuator/info",
            "/actuator/prometheus",   // prod에서는 내부 관리 포트(8081)로만 노출된다.
            "/error",
            "/api/ingredients/autocomplete"
    };

    private static final String DEMO_AUTH_PATH = "/api/auth/demo/**";
    private static final String[] ACCOUNT_PATHS = {"/api/users/me", "/api/users/me/**", "/api/me", "/api/me/**"};

    private final CorsProperties corsProperties;
    private final Environment environment;
    private final RestAuthenticationEntryPoint authenticationEntryPoint;
    private final RestAccessDeniedHandler accessDeniedHandler;
    private final JwtTokenProvider jwtTokenProvider;
    private final ObjectProvider<DemoSessionService> demoSessions;
    private final ObjectMapper objectMapper;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        boolean demo = environment.acceptsProfiles(Profiles.of("demo"));
        http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(handler -> handler
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> {
                    if (demo) {
                        auth.requestMatchers(HttpMethod.POST, "/api/auth/demo/login", "/api/auth/demo/refresh").permitAll()
                                .requestMatchers(DEMO_AUTH_PATH).authenticated()
                                .requestMatchers(HttpMethod.PUT, "/api/uploads/demo/{ticket}").permitAll()
                                .requestMatchers("/api/auth/**").denyAll()
                                .requestMatchers(HttpMethod.GET, ACCOUNT_PATHS).authenticated()
                                .requestMatchers(HttpMethod.HEAD, ACCOUNT_PATHS).authenticated()
                                .requestMatchers(ACCOUNT_PATHS).denyAll();
                    } else {
                        auth.requestMatchers(DEMO_AUTH_PATH).denyAll()
                                .requestMatchers("/api/auth/**").permitAll();
                    }
                    auth.requestMatchers(PUBLIC_PATHS).permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/recipes", "/api/recipes/*", "/api/recipes/*/comments",
                                    "/api/recipes/*/price",
                                    "/api/tags", "/api/ingredients").permitAll()
                            .anyRequest().authenticated();
                })
                .addFilterBefore(new JwtAuthenticationFilter(jwtTokenProvider, demoSessions.getIfAvailable(), objectMapper, demo),
                        UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(corsProperties.allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("Authorization"));
        config.setAllowCredentials(false);   // 쿠키를 쓰지 않는다.
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
