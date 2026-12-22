package vn.telehealth.common.security;

import org.springframework.security.oauth2.jwt.Jwt;

public final class Users {

    private Users() {}

    public static boolean hasRole(Jwt jwt, String role) {
        return new KeycloakRoleConverter().convert(jwt).stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_" + role));
    }

    public static String displayName(Jwt jwt) {
        var name = jwt.getClaimAsString("name");
        return name != null ? name : jwt.getClaimAsString("preferred_username");
    }
}
