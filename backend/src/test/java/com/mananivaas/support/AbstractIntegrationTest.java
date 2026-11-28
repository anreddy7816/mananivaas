package com.mananivaas.support;

import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.common.security.RateLimiter;
import com.mananivaas.notifications.NotificationConfig.InMemoryNotificationGateway;
import com.mananivaas.notifications.OutboundMessage;

/**
 * Real PostgreSQL for every integration test (ADR-0005): {@code TEST_DATABASE_URL} if set,
 * otherwise a Testcontainers {@code postgres:16-alpine}. The schema is rebuilt with Flyway
 * clean+migrate once per Spring context and all tables are truncated before each test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(AbstractIntegrationTest.FlywayResetConfig.class)
public abstract class AbstractIntegrationTest {

    private static PostgreSQLContainer<?> container;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        String url = System.getenv("TEST_DATABASE_URL");
        if (url != null && !url.isBlank()) {
            registry.add("spring.datasource.url", () -> url);
            registry.add("spring.datasource.username", () -> env("TEST_DATABASE_USERNAME", "postgres"));
            registry.add("spring.datasource.password", () -> env("TEST_DATABASE_PASSWORD", ""));
        } else {
            synchronized (AbstractIntegrationTest.class) {
                if (container == null) {
                    container = new PostgreSQLContainer<>("postgres:16-alpine");
                    container.start();
                }
            }
            registry.add("spring.datasource.url", container::getJdbcUrl);
            registry.add("spring.datasource.username", container::getUsername);
            registry.add("spring.datasource.password", container::getPassword);
        }
    }

    private static String env(String key, String def) {
        String v = System.getenv(key);
        return v == null ? def : v;
    }

    @TestConfiguration
    static class FlywayResetConfig {
        @Bean
        FlywayMigrationStrategy cleanMigrate() {
            return (Flyway flyway) -> {
                flyway.clean();
                flyway.migrate();
            };
        }
    }

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected ObjectMapper json;
    @Autowired
    protected Fixtures fixtures;
    @Autowired
    protected InMemoryNotificationGateway mailbox;
    @Autowired
    protected RateLimiter rateLimiter;

    @BeforeEach
    void resetState() {
        List<String> tables = jdbc.queryForList(
                "SELECT tablename FROM pg_tables WHERE schemaname = current_schema() AND tablename <> 'flyway_schema_history'",
                String.class);
        if (!tables.isEmpty()) {
            jdbc.execute("TRUNCATE TABLE " + String.join(", ", tables) + " CASCADE");
        }
        mailbox.clear();
        rateLimiter.reset();
    }

    protected JsonNode read(String body) throws Exception {
        return json.readTree(body);
    }

    protected String toJson(Object o) throws Exception {
        return json.writeValueAsString(o);
    }

    /** Extracts the raw token from the most recent email's link fragment. */
    protected String lastEmailToken(String toEmail) {
        List<OutboundMessage> sent = mailbox.sent();
        for (int i = sent.size() - 1; i >= 0; i--) {
            OutboundMessage m = sent.get(i);
            if (m.toEmail().equals(toEmail)) {
                String link = m.params().get("link");
                return link.substring(link.indexOf("#token=") + "#token=".length());
            }
        }
        throw new AssertionError("No email sent to " + toEmail);
    }
}
