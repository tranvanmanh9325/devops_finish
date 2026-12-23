package vn.telehealth.appointment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static vn.telehealth.common.test.TestTokens.as;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.telehealth.common.test.Containers;
import vn.telehealth.common.test.TestTokens;

@SpringBootTest(properties = {"app.hold=3s", "app.sweep-delay=200ms"})
@AutoConfigureMockMvc
@Import({TestTokens.class, Containers.class, BookingTest.Redis.class})
class BookingTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Redis {
        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redis() {
            return new GenericContainer<>("redis:8.12.2").withExposedPorts(6379);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired @org.springframework.beans.factory.annotation.Qualifier("redis") GenericContainer<?> redisContainer;
    @Autowired ObjectMapper json;
    @Autowired RabbitTemplate rabbit;
    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;

    private MvcResult send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
            String token, String body) throws Exception {
        request.header("Authorization", token);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(request).andReturn();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    /** A doctor with one future slot; returns the slot id. */
    private String slot(String doctor) throws Exception {
        send(put("/api/appointments/doctors/me"), as(doctor, "DOCTOR"),
                "{\"name\":\"BS " + doctor + "\",\"specialty\":\"Noi\"}");
        var start = Instant.now().plusSeconds(3600 + (long) (Math.random() * 100_000));
        var result = send(post("/api/appointments/slots"), as(doctor, "DOCTOR"),
                "{\"startAt\":\"" + start + "\",\"minutes\":20}");
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return body(result).get("id").asString();
    }

    private MvcResult book(String slot, String patient) throws Exception {
        return send(post("/api/appointments"), as(patient, "PATIENT"), "{\"slotId\":\"" + slot + "\"}");
    }

    private String booked(String slot, String patient) throws Exception {
        var result = book(slot, patient);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return body(result).get("id").asString();
    }

    private String status(String appointment, String patient) throws Exception {
        return body(send(get("/api/appointments/" + appointment), as(patient, "PATIENT"), null))
                .get("status").asString();
    }

    private void payment(String type, String appointment, UUID eventId) {
        var event = "{\"appointmentId\":\"" + appointment + "\",\"patientId\":\"p\",\"doctorId\":\"d\",\"fee\":1}";
        rabbit.send("telehealth", type, MessageBuilder.withBody(event.getBytes(StandardCharsets.UTF_8))
                .setMessageId(eventId.toString()).setType(type).build());
    }

    private long events(String type, String appointment) {
        return jdbc.sql("select count(*) from outbox where type = ? and payload like ?")
                .params(type, "%" + appointment + "%").query(Long.class).single();
    }

    private List<Integer> race(String slot) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(20)) {
            var futures = IntStream.range(0, 20).mapToObj(i -> pool.submit(() -> {
                start.await();
                return book(slot, "racer" + i).getResponse().getStatus();
            })).toList();
            start.countDown();
            var statuses = new java.util.ArrayList<Integer>();
            for (var future : futures) statuses.add(future.get());
            return statuses;
        }
    }

    @Test
    void onlyOneOfTwentySimultaneousBookingsWins() throws Exception {
        var statuses = race(slot("d-race"));
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(19);
    }

    @Test
    void theDatabaseStillBlocksDoubleBookingWhenRedisLosesEverything() throws Exception {
        var slot = slot("d-noredis");
        booked(slot, "p1");
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        assertThat(book(slot, "p2").getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void anUnpaidHoldExpiresAndTheSlotCanBeBookedAgain() throws Exception {
        var slot = slot("d-expire");
        var id = booked(slot, "p-expire");
        await().atMost(Duration.ofSeconds(15)).untilAsserted(
                () -> assertThat(status(id, "p-expire")).isEqualTo("EXPIRED"));
        assertThat(events("appointment.released", id)).isEqualTo(1);
        booked(slot, "p-next");
    }

    @Test
    void paymentConfirmsOnceEvenWhenDeliveredTwice() throws Exception {
        var id = booked(slot("d-pay"), "p-pay");
        var event = UUID.randomUUID();
        payment("payment.succeeded", id, event);
        payment("payment.succeeded", id, event);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(
                () -> assertThat(status(id, "p-pay")).isEqualTo("CONFIRMED"));
        Thread.sleep(500);
        assertThat(events("appointment.confirmed", id)).isEqualTo(1);
        assertThat(events("refund.requested", id)).isZero();
    }

    @Test
    void failedPaymentReleasesTheSlot() throws Exception {
        var slot = slot("d-fail");
        var id = booked(slot, "p-fail");
        payment("payment.failed", id, UUID.randomUUID());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(
                () -> assertThat(status(id, "p-fail")).isEqualTo("CANCELLED"));
        booked(slot, "p-after-fail");
    }

    @Test
    void moneyArrivingAfterExpiryIsRefunded() throws Exception {
        var id = booked(slot("d-late"), "p-late");
        await().atMost(Duration.ofSeconds(15)).untilAsserted(
                () -> assertThat(status(id, "p-late")).isEqualTo("EXPIRED"));
        payment("payment.succeeded", id, UUID.randomUUID());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(
                () -> assertThat(events("refund.requested", id)).isEqualTo(1));
        assertThat(status(id, "p-late")).isEqualTo("EXPIRED");
    }

    @Test
    void cancellingAConfirmedAppointmentAsksForARefund() throws Exception {
        var id = booked(slot("d-cancel"), "p-cancel");
        payment("payment.succeeded", id, UUID.randomUUID());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(
                () -> assertThat(status(id, "p-cancel")).isEqualTo("CONFIRMED"));
        var result = send(post("/api/appointments/" + id + "/cancel"), as("p-cancel", "PATIENT"), null);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(events("refund.requested", id)).isEqualTo(1);
    }

    @Test
    void strangersCannotSeeOrCancelAnAppointment() throws Exception {
        var id = booked(slot("d-private"), "p-owner");
        for (var token : List.of(as("p-other", "PATIENT"), as("d-other", "DOCTOR"))) {
            assertThat(send(get("/api/appointments/" + id), token, null).getResponse().getStatus()).isEqualTo(403);
        }
        assertThat(send(post("/api/appointments/" + id + "/cancel"), as("p-other", "PATIENT"), null)
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(send(get("/api/appointments/today"), as("p-other", "PATIENT"), null)
                .getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void aDoctorCannotCreateSlotsForSomeoneElseOrOverlappingOnes() throws Exception {
        slot("d-own");
        var start = Instant.now().plusSeconds(900_000);
        var forOther = send(post("/api/appointments/slots"), as("d-intruder", "DOCTOR"),
                "{\"doctorId\":\"d-own\",\"startAt\":\"" + start + "\",\"minutes\":20}");
        assertThat(forOther.getResponse().getStatus()).isEqualTo(403);
        var body = "{\"startAt\":\"" + start + "\",\"minutes\":20}";
        send(post("/api/appointments/slots"), as("d-own", "DOCTOR"), body);
        var overlap = send(post("/api/appointments/slots"), as("d-own", "DOCTOR"),
                "{\"startAt\":\"" + start.plusSeconds(600) + "\",\"minutes\":20}");
        assertThat(overlap.getResponse().getStatus()).isEqualTo(409);
    }

    private String slotStartingIn(String doctor, long seconds) throws Exception {
        send(put("/api/appointments/doctors/me"), as(doctor, "DOCTOR"), "{\"name\":\"BS\",\"specialty\":\"Noi\"}");
        var result = send(post("/api/appointments/slots"), as(doctor, "DOCTOR"),
                "{\"startAt\":\"" + Instant.now().plusSeconds(seconds) + "\",\"minutes\":5}");
        return body(result).get("id").asString();
    }

    private String confirmed(String slot, String patient) throws Exception {
        var id = booked(slot, patient);
        payment("payment.succeeded", id, UUID.randomUUID());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(
                () -> assertThat(status(id, patient)).isEqualTo("CONFIRMED"));
        return id;
    }

    private int cancel(String id, String user, String role) throws Exception {
        return send(post("/api/appointments/" + id + "/cancel"), as(user, role), null).getResponse().getStatus();
    }

    private String notificationsOf(String user) throws Exception {
        return send(get("/api/appointments/notifications"), as(user, "PATIENT"), null)
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void aPatientCannotCancelOnceTheRoomIsOpen() throws Exception {
        var id = confirmed(slotStartingIn("d-open", 300), "p-open");
        assertThat(cancel(id, "p-open", "PATIENT")).isEqualTo(409);
        assertThat(events("refund.requested", id)).isZero();
        assertThat(cancel(id, "d-open", "DOCTOR")).isEqualTo(200);
    }

    @Test
    void aVisitCannotBeCompletedLongBeforeItStarts() throws Exception {
        var id = confirmed(slot("d-early"), "p-early");
        assertThat(send(post("/api/appointments/" + id + "/complete"), as("d-early", "DOCTOR"), null)
                .getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void whenTheDoctorCancelsThePatientIsToldAndTheSlotCloses() throws Exception {
        var slot = slot("d-sick");
        var id = confirmed(slot, "p-told");
        assertThat(cancel(id, "d-sick", "DOCTOR")).isEqualTo(200);
        assertThat(notificationsOf("p-told")).contains("Bác sĩ đã hủy");
        assertThat(book(slot, "p-another").getResponse().getStatus()).isNotEqualTo(201);
    }

    @Test
    void aDoctorCanWithdrawAFreeSlotAndSeesTheirSchedule() throws Exception {
        var slot = slot("d-withdraw");
        assertThat(send(delete("/api/appointments/slots/" + slot), as("d-intruder", "DOCTOR"), null)
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(send(delete("/api/appointments/slots/" + slot), as("d-withdraw", "DOCTOR"), null)
                .getResponse().getStatus()).isEqualTo(204);
        assertThat(book(slot, "p-x").getResponse().getStatus()).isNotEqualTo(201);
        var kept = confirmed(slot("d-withdraw"), "p-kept");
        var schedule = send(get("/api/appointments/schedule"), as("d-withdraw", "DOCTOR"), null)
                .getResponse().getContentAsString();
        assertThat(schedule).contains(kept);
    }

    @Test
    void aHoldNeverOutlivesTheStartOfTheVisit() throws Exception {
        var result = book(slotStartingIn("d-soon", 2), "p-soon");
        var view = body(result);
        assertThat(Instant.parse(view.get("expiresAt").asString()))
                .isBeforeOrEqualTo(Instant.parse(view.get("startAt").asString()));
    }

    @Test
    void bookingStaysQuickWhenRedisStopsAnswering() throws Exception {
        var slot = slot("d-outage");
        var docker = redisContainer.getDockerClient();
        docker.pauseContainerCmd(redisContainer.getContainerId()).exec();
        try {
            var started = System.nanoTime();
            booked(slot, "p-outage");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
        } finally {
            docker.unpauseContainerCmd(redisContainer.getContainerId()).exec();
        }
    }

    private String freeSlots(String doctor) throws Exception {
        return send(get("/api/appointments/slots?doctorId=" + doctor), as("viewer", "PATIENT"), null)
                .getResponse().getContentAsString();
    }

    @Test
    void theFreeSlotListIsCachedAndDroppedWhenItChanges() throws Exception {
        var first = slot("d-cache");
        assertThat(freeSlots("d-cache")).contains(first);
        assertThat(redis.hasKey("schedule:d-cache")).isTrue();
        var second = slot("d-cache");
        assertThat(freeSlots("d-cache")).contains(first, second);
        booked(first, "p-cache");
        assertThat(freeSlots("d-cache")).contains(second).doesNotContain(first);
    }

    @Test
    void aConfirmedVisitIsRemindedOnceShortlyBeforeIt() throws Exception {
        send(put("/api/appointments/doctors/me"), as("d-remind", "DOCTOR"),
                "{\"name\":\"BS R\",\"specialty\":\"Noi\"}");
        var created = send(post("/api/appointments/slots"), as("d-remind", "DOCTOR"),
                "{\"startAt\":\"" + Instant.now().plusSeconds(1800) + "\",\"minutes\":15}");
        var id = booked(body(created).get("id").asString(), "p-remind");
        payment("payment.succeeded", id, UUID.randomUUID());
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(reminders("p-remind")).isEqualTo(1);
            assertThat(reminders("d-remind")).isEqualTo(1);
        });
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(2))
                .until(() -> reminders("p-remind") == 1);
    }

    private long reminders(String user) {
        return jdbc.sql("select count(*) from notification where user_id = ? and message like 'Nhắc lịch%'")
                .param(user).query(Long.class).single();
    }
}
