package vn.telehealth.emr.records;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import vn.telehealth.common.security.KeycloakRoleConverter;
import vn.telehealth.common.security.Users;

/** Who may touch a patient's data, and the record of every attempt. */
@Component
class Access {

    record Relation(UUID appointmentId, String doctorId, String patientId, boolean active) {}

    private final JdbcClient jdbc;
    private final HttpServletRequest request;

    Access(JdbcClient jdbc, HttpServletRequest request) {
        this.jdbc = jdbc;
        this.request = request;
    }

    boolean isSelf(Jwt jwt, String patientId) {
        return jwt.getSubject().equals(patientId) && Users.hasRole(jwt, "PATIENT");
    }

    boolean isTreating(Jwt jwt, String patientId) {
        return Users.hasRole(jwt, "DOCTOR")
                && jdbc.sql("select exists(select 1 from care_relation where doctor_id = ? and patient_id = ? and active)")
                        .params(jwt.getSubject(), patientId).query(Boolean.class).single();
    }

    /** A confirmed appointment; trying to write on a released one is logged as a refusal. */
    Relation relation(UUID appointmentId, Jwt jwt, String action) {
        var found = jdbc.sql("select * from care_relation where appointment_id = ?").param(appointmentId)
                .query(Relation.class).optional();
        found.filter(r -> !r.active()).ifPresent(r -> log(false, jwt, r.patientId(), action));
        return found.filter(Relation::active)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Lịch chưa được xác nhận"));
    }

    /** Logs before anything is read or changed, then refuses if not allowed. */
    void require(boolean allowed, Jwt jwt, String patientId, String action) {
        log(allowed, jwt, patientId, action);
        if (!allowed) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private void log(boolean allowed, Jwt jwt, String patientId, String action) {
        var roles = new KeycloakRoleConverter().convert(jwt).stream()
                .map(a -> a.getAuthority().substring(5))
                .collect(Collectors.joining(","));
        // Nginx sets X-Real-IP itself, overwriting anything the client sent.
        var ip = request.getHeader("X-Real-IP");
        jdbc.sql("""
                        insert into access_log(actor, actor_roles, patient_id, action, allowed, ip)
                        values (?, ?, ?, ?, ?, ?)""")
                .params(jwt.getSubject(), roles, patientId, action, allowed,
                        ip != null ? ip : request.getRemoteAddr())
                .update();
    }
}
