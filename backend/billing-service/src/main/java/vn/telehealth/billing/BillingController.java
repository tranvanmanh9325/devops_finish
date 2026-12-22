package vn.telehealth.billing;

import static vn.telehealth.common.messaging.DomainEvent.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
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
import vn.telehealth.common.messaging.Outbox;

/** Invoices with a simulated payment gateway and percentage-based health insurance. */
@RestController
@RequestMapping("/api/billing")
class BillingController {

    record Invoice(UUID appointmentId, String patientId, String doctorId, long fee, int discountPercent,
            long amount, String status, OffsetDateTime createdAt) {}

    record Insurance(String patientId, String cardNumber, int percent) {}

    record InsuranceRequest(@NotBlank @Size(max = 30) String cardNumber, @Min(0) @Max(100) int percent) {}

    record PayRequest(boolean success) {}

    private final JdbcClient jdbc;
    private final Outbox outbox;
    private final Inbox inbox;

    BillingController(JdbcClient jdbc, Outbox outbox, Inbox inbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.inbox = inbox;
    }

    @GetMapping("/invoices/mine")
    List<Invoice> mine(@AuthenticationPrincipal Jwt jwt) {
        return jdbc.sql("select * from invoice where patient_id = ? order by created_at desc limit 100")
                .param(jwt.getSubject()).query(Invoice.class).list();
    }

    @PostMapping("/invoices/{appointmentId}/pay")
    @PreAuthorize("hasRole('PATIENT')")
    @Transactional
    Invoice pay(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID appointmentId,
            @RequestBody PayRequest request) {
        var invoice = jdbc.sql("select * from invoice where appointment_id = ? and patient_id = ? for update")
                .params(appointmentId, jwt.getSubject()).query(Invoice.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chưa có hóa đơn"));
        if (!invoice.status().equals("UNPAID")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Hóa đơn không còn chờ thanh toán");
        }
        outbox.add(request.success() ? PAID : PAYMENT_FAILED,
                new DomainEvent(appointmentId, invoice.patientId(), invoice.doctorId(), invoice.fee()));
        return setStatus(appointmentId, request.success() ? "PAID" : "FAILED");
    }

    @PutMapping("/insurance/{patientId}")
    @PreAuthorize("hasAnyRole('NURSE', 'ADMIN')")
    @Transactional
    Insurance insure(@PathVariable String patientId, @Valid @RequestBody InsuranceRequest request) {
        jdbc.sql("""
                        update invoice set discount_percent = ?, amount = fee * (100 - ?) / 100
                        where patient_id = ? and status = 'UNPAID'""")
                .params(request.percent(), request.percent(), patientId).update();
        return jdbc.sql("""
                        insert into insurance(patient_id, card_number, percent) values (?, ?, ?)
                        on conflict (patient_id) do update
                        set card_number = excluded.card_number, percent = excluded.percent
                        returning *""")
                .params(patientId, request.cardNumber(), request.percent())
                .query(Insurance.class).single();
    }

    @RabbitListener(queues = "billing.q")
    void onEvent(Message message) {
        inbox.accept(message, (type, event) -> {
            var id = event.appointmentId();
            switch (type) {
                case HELD -> open(event);
                case RELEASED -> jdbc.sql(
                                "update invoice set status = 'VOID' where appointment_id = ? and status = 'UNPAID'")
                        .param(id).update();
                case REFUND_REQUESTED -> jdbc.sql(
                                "update invoice set status = 'REFUNDED' where appointment_id = ? and status = 'PAID'")
                        .param(id).update();
                default -> throw new IllegalArgumentException("Unexpected event " + type);
            }
        });
    }

    private void open(DomainEvent event) {
        var percent = jdbc.sql("select percent from insurance where patient_id = ?")
                .param(event.patientId()).query(Integer.class).optional().orElse(0);
        jdbc.sql("""
                        insert into invoice(appointment_id, patient_id, doctor_id, fee, discount_percent, amount, status)
                        values (?, ?, ?, ?, ?, ?, 'UNPAID') on conflict (appointment_id) do nothing""")
                .params(event.appointmentId(), event.patientId(), event.doctorId(), event.fee(), percent,
                        event.fee() * (100 - percent) / 100)
                .update();
    }

    private Invoice setStatus(UUID id, String status) {
        return jdbc.sql("update invoice set status = ? where appointment_id = ? returning *")
                .params(status, id).query(Invoice.class).single();
    }
}
