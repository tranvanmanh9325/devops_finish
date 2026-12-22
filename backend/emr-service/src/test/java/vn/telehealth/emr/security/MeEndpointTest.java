package vn.telehealth.emr.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import vn.telehealth.common.test.Containers;
import vn.telehealth.common.test.TestTokens;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestTokens.class, Containers.class})
class MeEndpointTest {

    @Autowired MockMvc mvc;

    private ResultActions me(String token) throws Exception {
        return mvc.perform(get("/api/emr/me").header("Authorization", "Bearer " + token));
    }

    @Test
    void noTokenIs401() throws Exception {
        mvc.perform(get("/api/emr/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void returnsSubjectAndOnlySystemRoles() throws Exception {
        var token = TestTokens.token(c ->
                c.claim("realm_access", Map.of("roles", List.of("PATIENT", "offline_access"))));

        me(token).andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value("u1"))
                .andExpect(jsonPath("$.username").value("an"))
                .andExpect(jsonPath("$.roles.length()").value(1))
                .andExpect(jsonPath("$.roles[0]").value("PATIENT"));
    }

    @Test
    void missingRealmAccessGivesEmptyRoles() throws Exception {
        me(TestTokens.token(c -> {})).andExpect(status().isOk())
                .andExpect(jsonPath("$.roles.length()").value(0));
    }

    @Test
    void expiredTokenIs401() throws Exception {
        var past = Instant.now().minusSeconds(3600);
        me(TestTokens.token(c -> c.issuedAt(past).expiresAt(past.plusSeconds(60))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void wrongAudienceIs401() throws Exception {
        me(TestTokens.token(c -> c.audience(List.of("telehealth-web"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingSubjectIs401() throws Exception {
        me(TestTokens.token(c -> c.claims(m -> m.remove("sub"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void wrongIssuerIs401() throws Exception {
        me(TestTokens.token(c -> c.issuer("http://evil.example/realms/telehealth")))
                .andExpect(status().isUnauthorized());
    }
}
