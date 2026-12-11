package com.whattocook.global.config;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.Profiles;
import org.springframework.util.StringUtils;

/** Validates demo activation and binds dedicated connections before any clients or Flyway start. */
public class DemoEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    private static final String DATABASE = "whattocook_demo";
    private static final String BUCKET = "whattocook-demo-images";

    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 1;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        boolean demo = environment.acceptsProfiles(Profiles.of("demo"));
        boolean explicitlyEnabled = "true".equals(environment.getProperty("DEMO_ENABLED"));
        if (demo != explicitlyEnabled || (demo && !Arrays.equals(environment.getActiveProfiles(), new String[]{"demo"}))) {
            throw new IllegalStateException("Demo requires the demo profile alone and DEMO_ENABLED=true");
        }
        if (!demo) {
            return;
        }

        rejectAlternativeConnections(environment, "spring.datasource.jndi-name",
                "spring.datasource.hikari.jdbc-url", "spring.datasource.hikari.data-source-class-name",
                "spring.flyway.url", "spring.flyway.user", "spring.flyway.password",
                "spring.data.redis.url", "spring.data.redis.sentinel.master", "spring.data.redis.cluster.nodes");

        String dbHost = required(environment, "DEMO_DB_HOST");
        String dbPort = environment.getProperty("DEMO_DB_PORT", "5432");
        // Prevent a JDBC parameter, second host or path from overriding the fixed database name.
        if (!dbHost.matches("[a-zA-Z0-9.-]+") || !dbPort.matches("[0-9]{1,5}")
                || Integer.parseInt(dbPort) < 1 || Integer.parseInt(dbPort) > 65535) {
            throw new IllegalStateException("Invalid DEMO_DB_HOST or DEMO_DB_PORT");
        }

        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("spring.datasource.url", "jdbc:postgresql://" + dbHost + ":" + dbPort + "/" + DATABASE);
        settings.put("spring.datasource.username", DATABASE);
        settings.put("spring.datasource.password", isolatedSecret(environment, "DEMO_DB_PASSWORD",
                "spring.datasource.password", "DB_PASSWORD", "whattocook"));
        settings.put("app.like.strategy", "lock");
        settings.put("spring.flyway.locations", "classpath:db/migration,classpath:db/demo");
        settings.put("spring.data.redis.host", required(environment, "DEMO_REDIS_HOST"));
        settings.put("spring.data.redis.port", environment.getProperty("DEMO_REDIS_PORT", "6379"));
        settings.put("spring.data.redis.username", "default");
        settings.put("spring.data.redis.password", isolatedSecret(environment, "DEMO_REDIS_PASSWORD",
                "spring.data.redis.password", "REDIS_PASSWORD", ""));
        settings.put("spring.data.redis.database", "0");
        settings.put("app.storage.endpoint", required(environment, "DEMO_STORAGE_ENDPOINT"));
        settings.put("app.storage.region", required(environment, "DEMO_STORAGE_REGION"));
        settings.put("app.storage.bucket", BUCKET);
        settings.put("app.storage.access-key", required(environment, "DEMO_STORAGE_ACCESS_KEY"));
        settings.put("app.storage.secret-key", isolatedSecret(environment, "DEMO_STORAGE_SECRET_KEY",
                "app.storage.secret-key", "STORAGE_SECRET_KEY", "whattocook-local"));
        settings.put("app.storage.public-base-url", required(environment, "DEMO_STORAGE_PUBLIC_BASE_URL"));
        settings.put("app.jwt.secret", isolatedSecret(environment, "DEMO_JWT_SECRET",
                "app.jwt.secret", "JWT_SECRET", "local-only-jwt-secret-change-me-0123456789"));
        String openAiKey = isolatedSecret(environment, "DEMO_OPENAI_API_KEY", "spring.ai.openai.api-key",
                "OPENAI_API_KEY", "local-placeholder-key");
        settings.put("spring.ai.openai.api-key", openAiKey);
        settings.put("spring.ai.openai.chat.api-key", openAiKey);
        settings.put("spring.ai.openai.base-url", "https://api.openai.com");
        settings.put("spring.ai.openai.chat.base-url", "https://api.openai.com");
        settings.put("app.cors.allowed-origins", required(environment, "DEMO_CORS_ALLOWED_ORIGINS"));
        environment.getPropertySources().addFirst(new MapPropertySource("demoConnections", settings));
    }

    private static String required(ConfigurableEnvironment environment, String name) {
        String value = environment.getProperty(name);
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException("Missing demo setting " + name);
        }
        return value;
    }

    private static String isolatedSecret(ConfigurableEnvironment environment, String name,
                                         String sharedProperty, String sharedVariable, String localDefault) {
        String value = required(environment, name);
        if (value.equals(localDefault) || value.equals(environment.getProperty(sharedProperty))
                || value.equals(environment.getProperty(sharedVariable))) {
            throw new IllegalStateException(name + " must use a dedicated demo credential");
        }
        return value;
    }

    private static void rejectAlternativeConnections(ConfigurableEnvironment environment, String... names) {
        for (String name : names) {
            if (StringUtils.hasText(environment.getProperty(name))) {
                throw new IllegalStateException("Setting is incompatible with demo: " + name);
            }
        }
    }
}
