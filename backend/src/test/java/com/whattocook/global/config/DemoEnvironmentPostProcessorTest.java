package com.whattocook.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class DemoEnvironmentPostProcessorTest {

    private final DemoEnvironmentPostProcessor processor = new DemoEnvironmentPostProcessor();

    @Test
    void defaultModeDoesNotApplyDemoConnections() {
        MockEnvironment environment = new MockEnvironment().withProperty("DB_URL", "jdbc:postgresql://prod/app");
        processor.postProcessEnvironment(environment, null);

        assertThat(environment.getPropertySources().contains("demoConnections")).isFalse();
    }

    @Test
    void demoRequiresAnExplicitOptInAndAnExclusiveProfile() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("demo");
        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, null))
                .hasMessageContaining("DEMO_ENABLED=true");

        environment.setProperty("DEMO_ENABLED", "true");
        environment.setActiveProfiles("demo", "prod");
        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, null))
                .hasMessageContaining("demo profile alone");

        environment.setActiveProfiles("prod");
        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, null))
                .hasMessageContaining("demo profile alone");
    }

    @Test
    void genericConnectionOverridesCannotReachProduction() {
        MockEnvironment environment = demoEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://prod-db/production")
                .withProperty("spring.data.redis.host", "prod-redis")
                .withProperty("app.storage.bucket", "prod-images")
                .withProperty("spring.ai.openai.chat.api-key", "prod-chat-key");
        processor.postProcessEnvironment(environment, null);

        assertThat(environment.getRequiredProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://demo-db:5432/whattocook_demo");
        assertThat(environment.getRequiredProperty("spring.data.redis.host")).isEqualTo("demo-redis");
        assertThat(environment.getRequiredProperty("app.storage.bucket")).isEqualTo("whattocook-demo-images");
        assertThat(environment.getRequiredProperty("spring.ai.openai.chat.api-key")).isEqualTo("demo-ai-key-for-test");
    }

    @Test
    void missingOrSharedCredentialsStopStartupWithoutPrintingSecrets() {
        MockEnvironment missing = demoEnvironment().withProperty("DEMO_STORAGE_SECRET_KEY", "");
        assertThatThrownBy(() -> processor.postProcessEnvironment(missing, null))
                .hasMessage("Missing demo setting DEMO_STORAGE_SECRET_KEY");

        MockEnvironment shared = demoEnvironment().withProperty("JWT_SECRET", "demo-signing-key-for-test");
        assertThatThrownBy(() -> processor.postProcessEnvironment(shared, null))
                .hasMessage("DEMO_JWT_SECRET must use a dedicated demo credential")
                .satisfies(failure -> {
                    StringWriter trace = new StringWriter();
                    failure.printStackTrace(new PrintWriter(trace));
                    assertThat(trace.toString()).doesNotContain("demo-signing-key-for-test");
                });
    }

    @Test
    void rejectsAlternateRedisConnectionAndInvalidDatabaseHost() {
        MockEnvironment redis = demoEnvironment().withProperty("spring.data.redis.url", "redis://prod-redis:6379");
        assertThatThrownBy(() -> processor.postProcessEnvironment(redis, null))
                .hasMessage("Setting is incompatible with demo: spring.data.redis.url");

        MockEnvironment database = demoEnvironment().withProperty("DEMO_DB_HOST", "demo-db:5432/prod?");
        assertThatThrownBy(() -> processor.postProcessEnvironment(database, null))
                .hasMessage("Invalid DEMO_DB_HOST or DEMO_DB_PORT");
    }

    private static MockEnvironment demoEnvironment() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("DEMO_ENABLED", "true")
                .withProperty("DEMO_DB_HOST", "demo-db")
                .withProperty("DEMO_DB_PASSWORD", "demo-db-password-for-test")
                .withProperty("DEMO_REDIS_HOST", "demo-redis")
                .withProperty("DEMO_REDIS_PASSWORD", "demo-redis-password-for-test")
                .withProperty("DEMO_STORAGE_ENDPOINT", "http://demo-storage:9000")
                .withProperty("DEMO_STORAGE_REGION", "us-east-1")
                .withProperty("DEMO_STORAGE_ACCESS_KEY", "demo-storage-access-key-for-test")
                .withProperty("DEMO_STORAGE_SECRET_KEY", "demo-storage-secret-key-for-test")
                .withProperty("DEMO_STORAGE_PUBLIC_BASE_URL", "http://localhost:9000/whattocook-demo-images")
                .withProperty("DEMO_JWT_SECRET", "demo-signing-key-for-test")
                .withProperty("DEMO_OPENAI_API_KEY", "demo-ai-key-for-test")
                .withProperty("DEMO_CORS_ALLOWED_ORIGINS", "https://demo.example.test");
        environment.setActiveProfiles("demo");
        return environment;
    }
}
