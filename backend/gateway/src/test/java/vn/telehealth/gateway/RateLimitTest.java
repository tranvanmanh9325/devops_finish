package vn.telehealth.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"app.rate.replenish=1", "app.rate.burst=3"})
@Import(StubJwt.class)
class RateLimitTest {

    static final GenericContainer<?> redis = new GenericContainer<>("redis:8.12.2").withExposedPorts(6379);
    static final DisposableServer backend = HttpServer.create().port(0)
            .handle((request, response) -> response.send()).bindNow();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        redis.start();
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("EMR_URI", () -> "http://localhost:" + backend.port());
    }

    @LocalServerPort int port;

    @Test
    void oneUserCannotFloodTheApi() {
        var client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
        var statuses = IntStream.range(0, 10).mapToObj(i -> client.get().uri("/api/emr/me")
                .header("Authorization", "Bearer good").exchange()
                .returnResult(Void.class).getStatus().value()).toList();
        assertThat(statuses).startsWith(200, 200, 200).contains(429);
    }
}
