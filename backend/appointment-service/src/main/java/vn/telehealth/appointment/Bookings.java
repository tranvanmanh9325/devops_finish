package vn.telehealth.appointment;

import static vn.telehealth.common.messaging.DomainEvent.*;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import vn.telehealth.common.messaging.DomainEvent;
import vn.telehealth.common.messaging.Inbox;
import vn.telehealth.common.messaging.Outbox;

/** The booking saga: hold, then confirm, cancel or expire. */
@Service
class Bookings {

    record View(UUID id, UUID slotId, String doctorId, String doctorName, String patientId, String patientName,
            OffsetDateTime startAt, OffsetDateTime endAt, String status, OffsetDateTime expiresAt, long fee) {}

    private static final Logger log = LoggerFactory.getLogger(Bookings.class);
    private static final String SELECT = """
            select a.id, a.slot_id, s.doctor_id, d.name as doctor_name, a.patient_id, a.patient_name,
                   s.start_at, s.end_at, a.status, a.expires_at, d.fee
            from appointment a join slot s on s.id = a.slot_id join doctor d on d.id = s.doctor_id
            """;

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm 'ngày' dd/MM");

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final StringRedisTemplate redis;
    private final Outbox outbox;
    private final Inbox inbox;
    private final Duration hold;
    private final Duration remindBefore;
    private final ScheduleCache cache;

    Bookings(JdbcClient jdbc, TransactionTemplate tx, StringRedisTemplate redis, Outbox outbox, Inbox inbox,
            @Value("${app.hold}") Duration hold, @Value("${app.remind-before}") Duration remindBefore,
            ScheduleCache cache) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.redis = redis;
        this.outbox = outbox;
        this.inbox = inbox;
        this.hold = hold;
        this.remindBefore = remindBefore;
        this.cache = cache;
    }

    Optional<View> find(UUID id) {
        return jdbc.sql(SELECT + "where a.id = ?").param(id).query(View.class).optional();
    }

    /** Appointments where the user is the patient or the doctor. */
    List<View> of(String userId) {
        return jdbc.sql(SELECT + "where a.patient_id = ? or s.doctor_id = ? order by s.start_at desc limit 100")
                .params(userId, userId).query(View.class).list();
    }

    List<View> today() {
        // Unpaid holds are listed too, so insurance can be entered before the patient pays.
        return jdbc.sql(SELECT + """
                        where a.status in ('PENDING_PAYMENT', 'CONFIRMED', 'COMPLETED')
                        and s.start_at >= now() - interval '12 hours' and s.start_at < now() + interval '36 hours'
                        order by s.start_at""")
                .query(View.class).list();
    }

    /** A doctor's visits from today on, soonest first. */
    List<View> schedule(String doctorId) {
        return jdbc.sql(SELECT + """
                        where s.doctor_id = ? and a.status in ('PENDING_PAYMENT', 'CONFIRMED', 'COMPLETED')
                        and s.start_at >= now() - interval '12 hours'
                        order by s.start_at limit 200""")
                .param(doctorId).query(View.class).list();
    }

    View hold(UUID slotId, String patientId, String patientName) {
        var key = "slot:" + slotId;
        if (!lock(key, patientId)) throw taken();
        try {
            return tx.execute(status -> {
                var doctor = jdbc.sql("""
                                select d.id as id, d.name as name, d.specialty as specialty, d.fee as fee
                                from slot s join doctor d on d.id = s.doctor_id
                                where s.id = ? and s.start_at > now() and not s.closed""")
                        .param(slotId).query(DoctorController.Doctor.class).optional()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ca khám không còn"));
                var id = UUID.randomUUID();
                jdbc.sql("""
                                insert into appointment(id, slot_id, patient_id, patient_name, status, expires_at)
                                select ?, s.id, ?, ?, 'PENDING_PAYMENT',
                                       least(now() + make_interval(secs => ?), s.start_at)
                                from slot s where s.id = ?""")
                        .params(id, patientId, patientName, hold.toMillis() / 1000.0, slotId)
                        .update();
                cache.changed(doctor.id());
                outbox.add(HELD, new DomainEvent(id, patientId, doctor.id(), doctor.fee()));
                return find(id).orElseThrow();
            });
        } catch (DuplicateKeyException e) {
            throw taken(); // the lock was lost but the index caught it
        } catch (RuntimeException e) {
            unlock(key);
            throw e;
        }
    }

    View cancel(UUID id, String by) {
        return tx.execute(status -> {
            var before = jdbc.sql("select status from appointment where id = ? for update")
                    .param(id).query(String.class).single();
            if (!before.equals("PENDING_PAYMENT") && !before.equals("CONFIRMED")) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Không hủy được lịch này");
            }
            var current = find(id).orElseThrow();
            var byPatient = by.equals(current.patientId());
            // Once the room is open the visit may already have happened: no self-service refund.
            if (byPatient && before.equals("CONFIRMED") && roomOpen(current)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Đã đến giờ khám, không tự hủy được");
            }
            // A slot the doctor or staff gave up must not go straight back on sale.
            if (!byPatient) jdbc.sql("update slot set closed = true where id = ?").param(current.slotId()).update();
            var view = close(id, "CANCELLED");
            if (before.equals("CONFIRMED")) outbox.add(REFUND_REQUESTED, event(view));
            if (!by.equals(view.doctorId())) notify(view.doctorId(), "Một lịch khám đã bị hủy");
            if (!byPatient) {
                notify(view.patientId(), by.equals(view.doctorId())
                        ? "Bác sĩ đã hủy lịch khám của bạn" : "Lịch khám của bạn đã bị hủy");
            }
            return view;
        });
    }

    View complete(UUID id) {
        var view = find(id).orElseThrow();
        if (!roomOpen(view)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Chưa đến giờ khám");
        var updated = jdbc.sql("update appointment set status = 'COMPLETED' where id = ? and status = 'CONFIRMED'")
                .param(id).update();
        if (updated == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Lịch chưa được xác nhận");
        return find(id).orElseThrow();
    }

    private static boolean roomOpen(View view) {
        return OffsetDateTime.now().isAfter(view.startAt().minusMinutes(10));
    }

    @Scheduled(fixedDelayString = "${app.sweep-delay}")
    void expireUnpaid() {
        tx.executeWithoutResult(status -> jdbc.sql("""
                        select id from appointment where status = 'PENDING_PAYMENT' and expires_at < now()
                        for update skip locked""")
                .query(UUID.class).list()
                .forEach(id -> {
                    var view = close(id, "EXPIRED");
                    notify(view.patientId(), "Lịch khám đã hết hạn thanh toán");
                }));
    }

    /** One reminder each to patient and doctor, shortly before a confirmed visit. */
    @Scheduled(fixedDelayString = "${app.sweep-delay}")
    void remind() {
        tx.executeWithoutResult(status -> jdbc.sql("""
                        update appointment a set reminded_at = now() from slot s
                        where s.id = a.slot_id and a.status = 'CONFIRMED' and a.reminded_at is null
                        and s.start_at > now() and s.start_at <= now() + make_interval(secs => ?)
                        returning a.id""")
                .param(remindBefore.toMillis() / 1000.0).query(UUID.class).list()
                .forEach(id -> {
                    var view = find(id).orElseThrow();
                    var at = CLOCK.format(view.startAt().atZoneSameInstant(VIETNAM));
                    notify(view.patientId(), "Nhắc lịch: bạn có lịch khám với " + view.doctorName() + " lúc " + at);
                    notify(view.doctorId(), "Nhắc lịch: bạn khám cho " + view.patientName() + " lúc " + at);
                }));
    }

    @RabbitListener(queues = "appointment.q")
    void onPayment(Message message) {
        inbox.accept(message, (type, event) -> {
            var id = event.appointmentId();
            var current = jdbc.sql("select status from appointment where id = ? for update")
                    .param(id).query(String.class).optional().orElse(null);
            if (current == null) {
                log.warn("Payment event for unknown appointment {}", id);
                return;
            }
            if (!type.equals(PAID) && !type.equals(PAYMENT_FAILED)) {
                throw new IllegalArgumentException("Unexpected event " + type);
            }
            if (type.equals(PAYMENT_FAILED)) {
                if (current.equals("PENDING_PAYMENT")) {
                    notify(close(id, "CANCELLED").patientId(), "Thanh toán không thành công, lịch đã hủy");
                }
                return;
            }
            var confirmed = jdbc.sql("""
                            update appointment set status = 'CONFIRMED'
                            where id = ? and status = 'PENDING_PAYMENT' and expires_at >= now()""")
                    .param(id).update() == 1;
            var view = find(id).orElseThrow();
            if (confirmed) {
                outbox.add(CONFIRMED, event(view));
                notify(view.patientId(), "Lịch khám đã được xác nhận");
                notify(view.doctorId(), "Bạn có lịch khám mới");
            } else if (!current.equals("CONFIRMED") && !current.equals("COMPLETED")) {
                if (current.equals("PENDING_PAYMENT")) close(id, "EXPIRED");
                outbox.add(REFUND_REQUESTED, event(view));
                notify(view.patientId(), "Tiền đến sau khi lịch đã đóng, sẽ được hoàn lại");
            }
        });
    }

    /** Ends a live appointment and frees its slot. Call inside a transaction. */
    private View close(UUID id, String status) {
        jdbc.sql("update appointment set status = ? where id = ?").params(status, id).update();
        var view = find(id).orElseThrow();
        outbox.add(RELEASED, event(view));
        unlock("slot:" + view.slotId());
        cache.changed(view.doctorId());
        return view;
    }

    private static DomainEvent event(View view) {
        return new DomainEvent(view.id(), view.patientId(), view.doctorId(), view.fee());
    }

    private void notify(String userId, String message) {
        jdbc.sql("insert into notification(user_id, message) values (?, ?)").params(userId, message).update();
    }

    // Redis is the fast first gate. If it is down, the unique index still holds.
    private boolean lock(String key, String owner) {
        try {
            return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, owner, hold));
        } catch (DataAccessException e) {
            log.warn("Redis unavailable, relying on the database");
            return true;
        }
    }

    // After commit: a slow Redis must not keep row locks open, and a rollback keeps the lock.
    private void unlock(String key) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    delete(key);
                }
            });
        } else {
            delete(key);
        }
    }

    private void delete(String key) {
        try {
            redis.delete(key);
        } catch (DataAccessException e) {
            log.warn("Redis unavailable, the lock expires by itself");
        }
    }

    private static ResponseStatusException taken() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Ca khám vừa có người đặt");
    }
}
