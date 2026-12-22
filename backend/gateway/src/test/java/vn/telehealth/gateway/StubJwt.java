package vn.telehealth.gateway;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import reactor.core.publisher.Mono;

/** Accepts only the token "good"; token validation itself is covered in emr-service. */
@TestConfiguration
class StubJwt {

    @Bean
    @Primary
    ReactiveJwtDecoder stubDecoder() {
        return token -> "good".equals(token)
                ? Mono.just(Jwt.withTokenValue(token).header("alg", "none").subject("u1").build())
                : Mono.error(new BadJwtException("bad token"));
    }
}
