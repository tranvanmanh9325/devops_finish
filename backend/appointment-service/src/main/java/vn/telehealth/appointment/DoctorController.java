package vn.telehealth.appointment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import vn.telehealth.common.security.Users;

@RestController
@RequestMapping("/api/appointments")
class DoctorController {

    record Doctor(String id, String name, String specialty, long fee) {}

    record DoctorRequest(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 100) String specialty) {}

    record FeeRequest(@Min(0) @Max(100_000_000) long fee) {}

    record SlotRequest(String doctorId, @NotNull Instant startAt, @Min(5) @Max(240) int minutes) {}

    record Slot(UUID id, String doctorId, OffsetDateTime startAt, OffsetDateTime endAt, boolean closed) {}

    private final JdbcClient jdbc;
    private final ScheduleCache cache;

    DoctorController(JdbcClient jdbc, ScheduleCache cache) {
        this.jdbc = jdbc;
        this.cache = cache;
    }

    @GetMapping("/doctors")
    List<Doctor> doctors() {
        return jdbc.sql("select * from doctor order by name").query(Doctor.class).list();
    }

    @PutMapping("/doctors/me")
    @PreAuthorize("hasRole('DOCTOR')")
    Doctor register(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody DoctorRequest request) {
        return jdbc.sql("""
                        insert into doctor(id, name, specialty) values (?, ?, ?)
                        on conflict (id) do update set name = excluded.name, specialty = excluded.specialty
                        returning *""")
                .params(jwt.getSubject(), request.name(), request.specialty())
                .query(Doctor.class).single();
    }

    @PutMapping("/doctors/{id}/fee")
    @PreAuthorize("hasRole('ADMIN')")
    Doctor fee(@PathVariable String id, @Valid @RequestBody FeeRequest request) {
        return jdbc.sql("update doctor set fee = ? where id = ? returning *")
                .params(request.fee(), id)
                .query(Doctor.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /** Future slots that nobody currently holds. */
    @GetMapping("/slots")
    List<Slot> free(@RequestParam String doctorId) {
        return cache.free(doctorId, () -> jdbc.sql("""
                        select s.* from slot s where s.doctor_id = ? and s.start_at > now()
                        and not s.closed and not exists (select 1 from appointment a where a.slot_id = s.id
                            and a.status in ('PENDING_PAYMENT', 'CONFIRMED', 'COMPLETED'))
                        order by s.start_at""")
                .param(doctorId).query(Slot.class).list());
    }

    @PostMapping("/slots")
    @PreAuthorize("hasAnyRole('DOCTOR', 'ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Slot create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SlotRequest request) {
        var doctorId = request.doctorId() == null ? jwt.getSubject() : request.doctorId();
        if (!doctorId.equals(jwt.getSubject()) && !Users.hasRole(jwt, "ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        // Locking the doctor row keeps two overlapping slots from being created at once.
        jdbc.sql("select id from doctor where id = ? for update").param(doctorId).query(String.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chưa có hồ sơ bác sĩ"));
        var start = request.startAt().atOffset(ZoneOffset.UTC);
        var end = start.plusMinutes(request.minutes());
        var overlaps = jdbc.sql("select count(*) from slot where doctor_id = ? and start_at < ? and end_at > ?")
                .params(doctorId, end, start).query(Long.class).single();
        if (overlaps > 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Trùng ca đã có");
        cache.changed(doctorId);
        try {
            return jdbc.sql("insert into slot(id, doctor_id, start_at, end_at) values (?, ?, ?, ?) returning *")
                    .params(UUID.randomUUID(), doctorId, start, end)
                    .query(Slot.class).single();
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Trùng ca đã có");
        }
    }

    /** Withdraws a slot nobody holds, for example one typed with the wrong date. */
    @DeleteMapping("/slots/{id}")
    @PreAuthorize("hasAnyRole('DOCTOR', 'ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void withdraw(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        var doctorId = jdbc.sql("select doctor_id from slot where id = ? for update").param(id)
                .query(String.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!doctorId.equals(jwt.getSubject()) && !Users.hasRole(jwt, "ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var held = jdbc.sql("""
                        select count(*) from appointment
                        where slot_id = ? and status in ('PENDING_PAYMENT', 'CONFIRMED', 'COMPLETED')""")
                .param(id).query(Long.class).single();
        if (held > 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Ca đã có người đặt, hãy hủy lịch");
        jdbc.sql("update slot set closed = true where id = ?").param(id).update();
        cache.changed(doctorId);
    }
}
