package vn.telehealth.emr.records;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import vn.telehealth.common.messaging.DomainEvent;
import vn.telehealth.common.messaging.Inbox;
import vn.telehealth.common.security.Users;

@RestController
@RequestMapping("/api/emr")
class RecordsController {

    record Profile(String patientId, String fullName, LocalDate dateOfBirth, String phone, String history) {}

    record ProfileRequest(@NotBlank @Size(max = 100) String fullName, LocalDate dateOfBirth,
            @Size(max = 20) String phone, @Size(max = 4000) String history) {}

    record RecordRequest(@NotNull UUID appointmentId, @NotBlank @Size(max = 4000) String diagnosis,
            @Size(max = 4000) String notes, @Size(max = 4000) String results) {}

    record RecordView(UUID id, UUID appointmentId, String doctorId, String diagnosis, String notes, String results,
            Instant createdAt) {}

    record VitalsRequest(@NotBlank @Size(max = 1000) String data) {}

    record VitalsView(UUID appointmentId, String data, Instant recordedAt) {}

    record Chart(List<RecordView> records, List<VitalsView> vitals) {}

    record LogEntry(long id, String actor, String actorRoles, String patientId, String action, boolean allowed,
            String ip, OffsetDateTime at) {}

    private final Access access;
    private final ProfileRepository profiles;
    private final RecordRepository records;
    private final VitalsRepository vitals;
    private final JdbcClient jdbc;
    private final Inbox inbox;

    RecordsController(Access access, ProfileRepository profiles, RecordRepository records,
            VitalsRepository vitals, JdbcClient jdbc, Inbox inbox) {
        this.access = access;
        this.profiles = profiles;
        this.records = records;
        this.vitals = vitals;
        this.jdbc = jdbc;
        this.inbox = inbox;
    }

    @GetMapping("/patients/{patientId}")
    Profile profile(@AuthenticationPrincipal Jwt jwt, @PathVariable String patientId) {
        var clinical = access.isSelf(jwt, patientId) || access.isTreating(jwt, patientId);
        access.require(clinical || Users.hasRole(jwt, "NURSE"), jwt, patientId, "READ_PROFILE");
        return profiles.findById(patientId)
                .map(p -> view(p, clinical))
                .orElseGet(() -> new Profile(patientId, "", null, null, null));
    }

    @PutMapping("/patients/{patientId}")
    Profile save(@AuthenticationPrincipal Jwt jwt, @PathVariable String patientId,
            @Valid @RequestBody ProfileRequest body) {
        var self = access.isSelf(jwt, patientId);
        access.require(self || Users.hasRole(jwt, "NURSE"), jwt, patientId, "WRITE_PROFILE");
        var profile = profiles.findById(patientId).orElseGet(PatientProfile::new);
        profile.patientId = patientId;
        profile.fullName = body.fullName();
        profile.dateOfBirth = body.dateOfBirth();
        profile.phone = body.phone();
        if (self) profile.history = body.history(); // staff edits never touch medical history
        return view(profiles.save(profile), self);
    }

    @GetMapping("/patients/{patientId}/records")
    Chart chart(@AuthenticationPrincipal Jwt jwt, @PathVariable String patientId) {
        access.require(access.isSelf(jwt, patientId) || access.isTreating(jwt, patientId), jwt, patientId,
                "READ_RECORDS");
        return new Chart(
                records.findByPatientIdOrderByCreatedAtDesc(patientId).stream().map(RecordsController::view).toList(),
                vitals.findByPatientIdOrderByRecordedAtDesc(patientId).stream()
                        .map(v -> new VitalsView(v.appointmentId, v.data, v.recordedAt)).toList());
    }

    @PostMapping("/records")
    @ResponseStatus(HttpStatus.CREATED)
    RecordView write(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody RecordRequest body) {
        var relation = access.relation(body.appointmentId(), jwt, "WRITE_RECORD");
        access.require(Users.hasRole(jwt, "DOCTOR") && relation.doctorId().equals(jwt.getSubject()), jwt,
                relation.patientId(), "WRITE_RECORD");
        var record = new MedicalRecord();
        record.id = UUID.randomUUID();
        record.appointmentId = relation.appointmentId();
        record.patientId = relation.patientId();
        record.doctorId = jwt.getSubject();
        record.diagnosis = body.diagnosis();
        record.notes = body.notes();
        record.results = body.results();
        record.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        return view(records.save(record));
    }

    @PutMapping("/appointments/{appointmentId}/vitals")
    VitalsView vitals(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID appointmentId,
            @Valid @RequestBody VitalsRequest body) {
        var relation = access.relation(appointmentId, jwt, "WRITE_VITALS");
        access.require(Users.hasRole(jwt, "NURSE"), jwt, relation.patientId(), "WRITE_VITALS");
        var entry = new Vitals();
        entry.appointmentId = appointmentId;
        entry.patientId = relation.patientId();
        entry.nurseId = jwt.getSubject();
        entry.data = body.data();
        entry.recordedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        vitals.save(entry);
        return new VitalsView(appointmentId, entry.data, entry.recordedAt);
    }

    @GetMapping("/audit")
    @PreAuthorize("hasRole('ADMIN')")
    List<LogEntry> audit(@RequestParam(required = false) String patientId) {
        return patientId == null
                ? jdbc.sql("select * from access_log order by id desc limit 200").query(LogEntry.class).list()
                : jdbc.sql("select * from access_log where patient_id = ? order by id desc limit 200")
                        .param(patientId).query(LogEntry.class).list();
    }

    @RabbitListener(queues = "emr.q")
    void onAppointment(Message message) {
        inbox.accept(message, (type, event) -> {
            var released = switch (type) {
                case DomainEvent.CONFIRMED -> false;
                case DomainEvent.RELEASED -> true;
                default -> throw new IllegalArgumentException("Unexpected event " + type);
            };
            // Release wins whatever the order: a late confirmation never reactivates.
            jdbc.sql("""
                            insert into care_relation(appointment_id, doctor_id, patient_id, active)
                            values (?, ?, ?, ?)
                            on conflict (appointment_id) do update set active = care_relation.active and excluded.active""")
                    .params(event.appointmentId(), event.doctorId(), event.patientId(), !released)
                    .update();
        });
    }

    private static Profile view(PatientProfile p, boolean clinical) {
        return new Profile(p.patientId, p.fullName, p.dateOfBirth, p.phone, clinical ? p.history : null);
    }

    private static RecordView view(MedicalRecord r) {
        return new RecordView(r.id, r.appointmentId, r.doctorId, r.diagnosis, r.notes, r.results, r.createdAt);
    }
}
