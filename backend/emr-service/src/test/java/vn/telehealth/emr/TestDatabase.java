package vn.telehealth.emr;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/** Like production: migrations run as the owner, the service as a user with fewer rights. */
@TestConfiguration(proxyBeanMethods = false)
public class TestDatabase {

    public static final String KEY_1 = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    @Bean
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:19.0").withInitScript("roles.sql");
    }

    @Bean
    DynamicPropertyRegistrar database(PostgreSQLContainer postgres) {
        return registry -> {
            registry.add("spring.datasource.url", postgres::getJdbcUrl);
            registry.add("spring.datasource.username", () -> "emr_app");
            registry.add("spring.datasource.password", () -> "app-test");
            registry.add("spring.flyway.url", postgres::getJdbcUrl);
            registry.add("spring.flyway.user", postgres::getUsername);
            registry.add("spring.flyway.password", postgres::getPassword);
            registry.add("app.crypto.keys", () -> "1:" + KEY_1);
        };
    }

    @Bean
    @ServiceConnection
    RabbitMQContainer rabbit() {
        return new RabbitMQContainer("rabbitmq:4.4.2");
    }
}
