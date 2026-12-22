package vn.telehealth.gateway;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(TestTokens.class)
class GatewayTokenTest {

    @LocalServerPort int port;

    private void rejected(String token) {
        WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build()
                .get().uri("/api/emr/me").header("Authorization", "Bearer " + token)
                .exchange().expectStatus().isUnauthorized();
    }

    @Test
    void wrongIssuerIs401() {
        rejected(TestTokens.token(c -> c.issuer("http://evil.example/realms/telehealth")));
    }

    @Test
    void wrongAudienceIs401() {
        rejected(TestTokens.token(c -> c.audience(List.of("telehealth-web"))));
    }

    @Test
    void missingSubjectIs401() {
        rejected(TestTokens.token(c -> c.claims(m -> m.remove("sub"))));
    }
}
