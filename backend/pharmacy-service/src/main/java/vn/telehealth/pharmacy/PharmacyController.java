package vn.telehealth.pharmacy;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import vn.telehealth.common.messaging.DomainEvent;
import vn.telehealth.common.messaging.Inbox;
import vn.telehealth.common.security.Users;

@RestController
@RequestMapping("/api/pharmacy")
class PharmacyController {

    record Drug(UUID id, String name, String unit, int stock) {}

    record DrugRequest(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 20) String unit,
            @Min(0) int stock) {}

    record StockRequest(@Min(-100_000) @Max(100_000) int add) {}

    record ItemRequest(@NotNull UUID drugId, @Min(1) @Max(1000) int quantity,
            @NotBlank @Size(max = 200) String dosage) {}

    record PrescriptionRequest(@NotNull UUID appointmentId, @NotEmpty @Size(max = 30) List<@Valid ItemRequest> items) {}

    record Item(UUID drugId, String name, String unit, int quantity, String dosage) {}

    record Header(UUID id, UUID appointmentId, String patientId, String doctorId, String status,
            OffsetDateTime createdAt) {}

    record Prescription(UUID id, UUID appointmentId, String patientId, String doctorId, String status,
            OffsetDateTime createdAt, List<Item> items) {}

    private final JdbcClient jdbc;
    private final Inbox inbox;
    private final Audit audit;

    record LogEntry(long id, String actor, String actorRoles, String patientId, String action, boolean allowed,
            String ip, OffsetDateTime at) {}

    private record Relation(String doctorId, String patientId, boolean active) {}

    PharmacyController(JdbcClient jdbc, Inbox inbox, Audit audit) {
        this.audit = audit;
        this.jdbc = jdbc;
        this.inbox = inbox;
    }

    @GetMapping("/drugs")
    @PreAuthorize("hasAnyRole('DOCTOR', 'NURSE', 'ADMIN')")
    List<Drug> drugs() {
        return jdbc.sql("select * from drug order by name").query(Drug.class).list();
    }

    @PostMapping("/drugs")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    Drug add(@Valid @RequestBody DrugRequest body) {
        try {
            return jdbc.sql("insert into drug(id, name, unit, stock) values (?, ?, ?, ?) returning *")
                    .params(UUID.randomUUID(), body.name(), body.unit(), body.stock())
                    .query(Drug.class).single();
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Thuốc đã có trong danh mục");
        }
    }

    @PutMapping("/drugs/{id}/stock")
    @PreAuthorize("hasAnyRole('NURSE', 'ADMIN')")
    Drug restock(@PathVariable UUID id, @Valid @RequestBody StockRequest body) {
        // A change, not a new total: dispensing may have happened since the page was loaded.
        var updated = jdbc.sql("update drug set stock = stock + ? where id = ? and stock + ? >= 0 returning *")
                .params(body.add(), id, body.add())
                .query(Drug.class).optional();
        return updated.orElseThrow(
                () -> new ResponseStatusException(HttpStatus.CONFLICT, "Không đủ tồn kho để trừ"));
    }

    @PostMapping("/prescriptions")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Prescription prescribe(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PrescriptionRequest body) {
        var relation = jdbc.sql("select doctor_id, patient_id, active from care_relation where appointment_id = ?")
                .param(body.appointmentId()).query(Relation.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        audit.require(Users.hasRole(jwt, "DOCTOR") && relation.active() && relation.doctorId().equals(jwt.getSubject()),
                jwt, relation.patientId(), "WRITE_PRESCRIPTION");
        // The draft opened by the confirmation is taken over; a further prescription gets its own row.
        var id = jdbc.sql("""
                        update prescription set status = 'ISSUED', created_at = now()
                        where appointment_id = ? and status = 'DRAFT' returning id""")
                .param(body.appointmentId()).query(UUID.class).optional()
                .orElseGet(() -> jdbc.sql("""
                                insert into prescription(id, appointment_id, patient_id, doctor_id, status)
                                values (?, ?, ?, ?, 'ISSUED') returning id""")
                        .params(UUID.randomUUID(), body.appointmentId(), relation.patientId(), jwt.getSubject())
                        .query(UUID.class).single());
        for (var item : body.items()) {
            var added = jdbc.sql("""
                            insert into prescription_item(prescription_id, drug_id, quantity, dosage)
                            select ?, d.id, ?, ? from drug d where d.id = ?
                            on conflict do nothing""")
                    .params(id, item.quantity(), item.dosage(), item.drugId()).update();
            if (added == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thuốc không tồn tại hoặc bị lặp");
            }
        }
        return load(id);
    }

    /** The patient's prescriptions, or the ones a doctor wrote. */
    @GetMapping("/prescriptions/mine")
    List<Prescription> mine(@AuthenticationPrincipal Jwt jwt) {
        var found = jdbc.sql("""
                        select id from prescription where (patient_id = ? and status <> 'DRAFT') or doctor_id = ?
                        order by created_at desc limit 50""")
                .params(jwt.getSubject(), jwt.getSubject()).query(UUID.class).list()
                .stream().map(this::load).toList();
        var patients = found.stream().map(Prescription::patientId).collect(Collectors.toSet());
        if (Users.hasRole(jwt, "PATIENT")) patients.add(jwt.getSubject());
        patients.forEach(patient -> audit.record(true, jwt, patient, "READ_PRESCRIPTIONS"));
        return found;
    }

    @GetMapping("/prescriptions")
    @PreAuthorize("hasRole('NURSE')")
    List<Prescription> waiting(@AuthenticationPrincipal Jwt jwt) {
        var found = jdbc.sql("select id from prescription where status = 'ISSUED' order by created_at limit 50")
                .query(UUID.class).list().stream().map(this::load).toList();
        found.stream().map(Prescription::patientId).distinct()
                .forEach(patient -> audit.record(true, jwt, patient, "READ_PRESCRIPTIONS"));
        return found;
    }

    @GetMapping("/audit")
    @PreAuthorize("hasRole('ADMIN')")
    List<LogEntry> log() {
        return jdbc.sql("select * from access_log order by id desc limit 200").query(LogEntry.class).list();
    }

    @PostMapping("/prescriptions/{id}/dispense")
    @Transactional
    Prescription dispense(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        var nurse = Users.hasRole(jwt, "NURSE");
        jdbc.sql("select patient_id from prescription where id = ?").param(id).query(String.class).optional()
                .ifPresent(patient -> audit.require(nurse, jwt, patient, "DISPENSE"));
        if (!nurse) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var claimed = jdbc.sql("update prescription set status = 'DISPENSED' where id = ? and status = 'ISSUED'")
                .param(id).update();
        if (claimed == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn đã phát hoặc không tồn tại");
        var prescription = load(id);
        // Same order in every transaction, so two dispensings cannot deadlock.
        prescription.items().stream().sorted(java.util.Comparator.comparing(Item::drugId)).forEach(item -> {
            var taken = jdbc.sql("update drug set stock = stock - ? where id = ? and stock >= ?")
                    .params(item.quantity(), item.drugId(), item.quantity()).update();
            if (taken == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Không đủ tồn kho: " + item.name());
            }
        });
        return prescription;
    }

    @RabbitListener(queues = "pharmacy.q")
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
            jdbc.sql("""
                            insert into prescription(id, appointment_id, patient_id, doctor_id, status)
                            select ?, r.appointment_id, r.patient_id, r.doctor_id, 'DRAFT' from care_relation r
                            where r.appointment_id = ? and r.active
                            and not exists (select 1 from prescription p where p.appointment_id = r.appointment_id)""")
                    .params(UUID.randomUUID(), event.appointmentId()).update();
            jdbc.sql("""
                            delete from prescription where appointment_id = ? and status = 'DRAFT'
                            and exists (select 1 from care_relation r where r.appointment_id = ? and not r.active)""")
                    .params(event.appointmentId(), event.appointmentId()).update();
        });
    }

    private Prescription load(UUID id) {
        var header = jdbc.sql("select * from prescription where id = ?").param(id).query(Header.class).single();
        var items = jdbc.sql("""
                        select i.drug_id, d.name, d.unit, i.quantity, i.dosage
                        from prescription_item i join drug d on d.id = i.drug_id
                        where i.prescription_id = ? order by d.name""")
                .param(id).query(Item.class).list();
        return new Prescription(header.id(), header.appointmentId(), header.patientId(), header.doctorId(),
                header.status(), header.createdAt(), items);
    }
}
