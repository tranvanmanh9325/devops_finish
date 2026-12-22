package vn.telehealth.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(StubJwt.class)
class GatewayRoutingTest {

    record Received(String path, String authorization) {}

    static final List<Received> received = new CopyOnWriteArrayList<>();
    static final DisposableServer backend = HttpServer.create()
            .port(0)
            .handle((request, response) -> {
                received.add(new Received(request.uri(), request.requestHeaders().get("Authorization")));
                return response.sendString(Mono.just("ok"));
            })
            .bindNow();

    @DynamicPropertySource
    static void emrUri(DynamicPropertyRegistry registry) {
        registry.add("EMR_URI", () -> "http://localhost:" + backend.port());
    }

    @AfterAll
    static void stop() {
        backend.disposeNow();
    }

    @LocalServerPort int port;
    WebTestClient client;

    @BeforeEach
    void setUp() {
        received.clear();
        client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void rejectsWithoutToken() {
        client.get().uri("/api/emr/me").exchange().expectStatus().isUnauthorized();
        assertThat(received).isEmpty();
    }

    @Test
    void forwardsPathAndAuthorization() {
        client.get().uri("/api/emr/me").header("Authorization", "Bearer good")
                .exchange().expectStatus().isOk();
        assertThat(received).containsExactly(new Received("/api/emr/me", "Bearer good"));
    }

    @Test
    void unknownRouteIs404() {
        client.get().uri("/api/nope").header("Authorization", "Bearer good")
                .exchange().expectStatus().isNotFound();
    }
}
