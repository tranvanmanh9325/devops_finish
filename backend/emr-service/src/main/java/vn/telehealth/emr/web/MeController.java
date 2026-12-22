package vn.telehealth.emr.web;

import java.util.List;
import java.util.Set;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MeController {

    private static final Set<String> SYSTEM_ROLES = Set.of("PATIENT", "DOCTOR", "NURSE", "ADMIN");

    public record MeResponse(String subject, String username, List<String> roles) {}

    @GetMapping("/api/emr/me")
    public MeResponse me(JwtAuthenticationToken authentication) {
        var roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(a -> a.startsWith("ROLE_"))
                .map(a -> a.substring("ROLE_".length()))
                .filter(SYSTEM_ROLES::contains)
                .sorted()
                .toList();
        var jwt = authentication.getToken();
        return new MeResponse(jwt.getSubject(), jwt.getClaimAsString("preferred_username"), roles);
    }
}
