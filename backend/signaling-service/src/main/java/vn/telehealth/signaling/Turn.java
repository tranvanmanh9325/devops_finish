package vn.telehealth.signaling;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Temporary TURN credentials, checked by coturn with the same secret (use-auth-secret). */
@Component
class Turn {

    record IceServer(List<String> urls, String username, String credential) {}

    private final byte[] secret;
    private final List<String> urls;
    private final Duration ttl;

    Turn(@Value("${app.turn.secret}") String secret, @Value("${app.turn.urls}") String urls,
            @Value("${app.turn.ttl}") Duration ttl) {
        if (secret.length() < 16) throw new IllegalStateException("TURN_SECRET needs at least 16 characters");
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.urls = Arrays.asList(urls.split(","));
        this.ttl = ttl;
    }

    List<IceServer> serversFor(String userId) {
        var username = Instant.now().plus(ttl).getEpochSecond() + ":" + userId;
        try {
            var mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            var credential = Base64.getEncoder()
                    .encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
            return List.of(new IceServer(urls, username, credential));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
