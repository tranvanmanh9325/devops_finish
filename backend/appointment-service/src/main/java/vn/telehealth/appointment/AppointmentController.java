package vn.telehealth.appointment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import vn.telehealth.common.security.Users;

@RestController
@RequestMapping("/api/appointments")
class AppointmentController {

    record BookRequest(@NotNull UUID slotId) {}

    record Notification(long id, String message, OffsetDateTime createdAt) {}

    private final Bookings bookings;
    private final JdbcClient jdbc;

    AppointmentController(Bookings bookings, JdbcClient jdbc) {
        this.bookings = bookings;
        this.jdbc = jdbc;
    }

    @PostMapping
    @PreAuthorize("hasRole('PATIENT')")
    @ResponseStatus(HttpStatus.CREATED)
    Bookings.View book(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody BookRequest request) {
        return bookings.hold(request.slotId(), jwt.getSubject(), Users.displayName(jwt));
    }

    @GetMapping("/mine")
    List<Bookings.View> mine(@AuthenticationPrincipal Jwt jwt) {
        return bookings.of(jwt.getSubject());
    }

    @GetMapping("/schedule")
    @PreAuthorize("hasRole('DOCTOR')")
    List<Bookings.View> schedule(@AuthenticationPrincipal Jwt jwt) {
        return bookings.schedule(jwt.getSubject());
    }

    @GetMapping("/today")
    @PreAuthorize("hasAnyRole('NURSE', 'ADMIN')")
    List<Bookings.View> today() {
        return bookings.today();
    }

    @GetMapping("/notifications")
    List<Notification> notifications(@AuthenticationPrincipal Jwt jwt) {
        return jdbc.sql("select id, message, created_at from notification where user_id = ? order by id desc limit 20")
                .param(jwt.getSubject()).query(Notification.class).list();
    }

    @GetMapping("/{id}")
    Bookings.View one(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        var view = load(id);
        var allowed = isParticipant(jwt, view) || Users.hasRole(jwt, "NURSE") || Users.hasRole(jwt, "ADMIN");
        if (!allowed) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return view;
    }

    @PostMapping("/{id}/cancel")
    Bookings.View cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        var view = load(id);
        if (!isParticipant(jwt, view) && !Users.hasRole(jwt, "ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return bookings.cancel(id, jwt.getSubject());
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize("hasRole('DOCTOR')")
    Bookings.View complete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        if (!load(id).doctorId().equals(jwt.getSubject())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return bookings.complete(id);
    }

    private Bookings.View load(UUID id) {
        return bookings.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static boolean isParticipant(Jwt jwt, Bookings.View view) {
        return jwt.getSubject().equals(view.patientId()) || jwt.getSubject().equals(view.doctorId());
    }
}
