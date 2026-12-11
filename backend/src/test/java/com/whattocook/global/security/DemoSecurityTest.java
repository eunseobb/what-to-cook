package com.whattocook.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.whattocook.global.config.CorsProperties;
import com.whattocook.user.controller.AuthController;
import com.whattocook.user.demo.DemoSessionService;
import com.whattocook.user.service.AuthService;
import com.whattocook.user.service.SocialAuthService;
import jakarta.servlet.Filter;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

class DemoSecurityTest {

    private static final UUID SESSION = UUID.randomUUID();

    @Test
    void demoBlocksStandardAuthAndAccountChangesEvenWithValidJwt() throws Exception {
        try (var context = context("demo")) {
            assertThat(context.getBeansOfType(AuthController.class)).isEmpty();
            MockMvc mvc = mvc(context);
            String demoToken = bearer(context);

            for (String path : List.of("/signup", "/login", "/oauth/google", "/refresh", "/logout")) {
                mvc.perform(post("/api/auth" + path).header(HttpHeaders.AUTHORIZATION, demoToken))
                        .andExpect(status().isForbidden());
            }

            mvc.perform(put("/api/users/me/onboarding").header(HttpHeaders.AUTHORIZATION, demoToken))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/api/users/me/onboarding").header(HttpHeaders.AUTHORIZATION, demoToken))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void demoRejectsUnleasedAndOldJwtAtTheFilter() throws Exception {
        try (var context = context("demo")) {
            MockMvc mvc = mvc(context);
            JwtTokenProvider jwt = context.getBean(JwtTokenProvider.class);
            for (String token : List.of(jwt.createAccessToken(1L), jwt.createDemoAccessToken(1L, UUID.randomUUID()))) {
                mvc.perform(get("/api/users/me/onboarding").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                        .andExpect(status().isUnauthorized());
            }
        }
    }

    @Test
    void demoFailsClosedWhenTheLeaseStoreIsUnavailable() throws Exception {
        try (var context = context("demo")) {
            DemoSessionService sessions = context.getBean(DemoSessionService.class);
            doThrow(new DataAccessResourceFailureException("test Redis failure"))
                    .when(sessions).withActiveSession(eq(1L), eq(SESSION), anyBoolean(), any());
            mvc(context).perform(get("/api/users/me/onboarding").header(HttpHeaders.AUTHORIZATION, bearer(context)))
                    .andExpect(status().isServiceUnavailable());
        }
    }

    @Test
    void prodKeepsStandardAuthAndDoesNotExposeDemoAuth() throws Exception {
        try (var context = context("prod")) {
            assertThat(context.getBeansOfType(AuthController.class)).hasSize(1);
            MockMvc mvc = mvc(context);
            String token = bearer(context);

            mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest());
            mvc.perform(post("/api/auth/demo/login").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isForbidden());
            mvc.perform(put("/api/users/me/onboarding").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isOk());
        }
    }

    private static AnnotationConfigWebApplicationContext context(String profile) {
        var context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.getEnvironment().setActiveProfiles(profile);
        context.register(MvcConfig.class);
        context.refresh();
        return context;
    }

    private static MockMvc mvc(AnnotationConfigWebApplicationContext context) {
        return MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private static String bearer(AnnotationConfigWebApplicationContext context) {
        JwtTokenProvider jwt = context.getBean(JwtTokenProvider.class);
        return "Bearer " + (List.of(context.getEnvironment().getActiveProfiles()).contains("demo")
                ? jwt.createDemoAccessToken(1L, SESSION) : jwt.createAccessToken(1L));
    }

    @TestConfiguration
    @EnableWebMvc
    @Import({SecurityConfig.class, JwtTokenProvider.class, RestAuthenticationEntryPoint.class,
            RestAccessDeniedHandler.class, AuthController.class, AccountController.class})
    static class MvcConfig {

        @Bean
        JwtProperties jwtProperties() {
            return new JwtProperties("test-only-jwt-secret-0123456789-abcdefghij",
                    Duration.ofMinutes(30), Duration.ofDays(14));
        }

        @Bean
        CorsProperties corsProperties() {
            return new CorsProperties(List.of());
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        @Profile("demo")
        DemoSessionService demoSessionService() {
            DemoSessionService sessions = mock(DemoSessionService.class);
            when(sessions.withActiveSession(eq(1L), eq(SESSION), anyBoolean(), any())).thenAnswer(call -> {
                call.getArgument(3, Runnable.class).run();
                return true;
            });
            return sessions;
        }

        @Bean
        AuthService authService() {
            return mock(AuthService.class);
        }

        @Bean
        SocialAuthService socialAuthService() {
            return mock(SocialAuthService.class);
        }
    }

    @TestComponent
    @RestController
    static class AccountController {

        @GetMapping("/api/users/me/onboarding")
        void view() {
        }

        @PutMapping("/api/users/me/onboarding")
        void edit() {
        }
    }
}
