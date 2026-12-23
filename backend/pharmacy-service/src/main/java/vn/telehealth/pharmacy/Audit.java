package vn.telehealth.pharmacy;

import jakarta.servlet.http.HttpServletRequest;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import vn.telehealth.common.security.KeycloakRoleConverter;

/** Who looked at or changed a patient's prescriptions, refusals included. */
@Component
class Audit {

    private final JdbcClient jdbc;
    private final HttpServletRequest request;
    private final TransactionTemplate own;

    Audit(JdbcClient jdbc, HttpServletRequest request, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.request = request;
        // Its own transaction: a refusal must stay logged when the request rolls back.
        this.own = new TransactionTemplate(manager);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    void require(boolean allowed, Jwt jwt, String patientId, String action) {
        record(allowed, jwt, patientId, action);
        if (!allowed) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    void record(boolean allowed, Jwt jwt, String patientId, String action) {
        var roles = new KeycloakRoleConverter().convert(jwt).stream()
                .map(a -> a.getAuthority().substring(5))
                .collect(Collectors.joining(","));
        var header = request.getHeader("X-Real-IP");
        var ip = header != null ? header : request.getRemoteAddr();
        own.executeWithoutResult(status -> {
            // Lists refresh by themselves: the same allowed read is noted once a minute.
            if (allowed && action.startsWith("READ_") && jdbc.sql("""
                            select exists(select 1 from access_log where actor = ? and patient_id = ? and action = ?
                                and allowed and at > now() - interval '1 minute')""")
                    .params(jwt.getSubject(), patientId, action).query(Boolean.class).single()) {
                return;
            }
            jdbc.sql("insert into access_log(actor, actor_roles, patient_id, action, allowed, ip) values (?,?,?,?,?,?)")
                    .params(jwt.getSubject(), roles, patientId, action, allowed, ip)
                    .update();
        });
    }
}
