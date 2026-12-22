package vn.telehealth.common.test;

import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.JWKSet;
import java.time.Instant;
import java.util.function.Consumer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Signs real tokens with a throwaway key; the production validator still runs. */
@TestConfiguration
public class TestTokens {

    public static final String ISSUER = "http://localhost/auth/realms/telehealth";
    private static final RSAKey KEY = generate();

    private static RSAKey generate() {
        try {
            return new RSAKeyGenerator(2048).keyID("test").generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String token(Consumer<JwtClaimsSet.Builder> customizer) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject("u1")
                .audience(java.util.List.of("telehealth-api"))
                .issuedAt(now.minusSeconds(10))
                .expiresAt(now.plusSeconds(300))
                .claim("preferred_username", "an");
        customizer.accept(claims);
        var encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(KEY)));
        return encoder.encode(JwtEncoderParameters.from(claims.build())).getTokenValue();
    }

    /** A token for one user with one role, the shape Keycloak issues. */
    public static String as(String userId, String role) {
        return "Bearer " + token(c -> c.subject(userId)
                .claim("preferred_username", userId)
                .claim("realm_access", java.util.Map.of("roles", java.util.List.of(role))));
    }

    @Bean
    @Primary
    JwtDecoder testJwtDecoder(OAuth2TokenValidator<Jwt> validator) throws Exception {
        var decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
        decoder.setJwtValidator(validator);
        return decoder;
    }
}
