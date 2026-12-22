package vn.telehealth.gateway;

import java.time.Duration;
import org.springframework.boot.SpringApplication;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }

    // A recreated container gets a new address; do not remember the old one for Docker's 10 minutes.
    @Bean
    HttpClientCustomizer refreshDns() {
        return client -> client.resolver(spec -> spec.cacheMaxTimeToLive(Duration.ofSeconds(5)));
    }
}
