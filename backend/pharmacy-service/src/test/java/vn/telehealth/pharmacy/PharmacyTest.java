package vn.telehealth.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static vn.telehealth.common.test.TestTokens.as;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;
import vn.telehealth.common.test.Containers;
import vn.telehealth.common.test.TestTokens;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestTokens.class, Containers.class})
class PharmacyTest {

    @Autowired MockMvc mvc;
    @Autowired RabbitTemplate rabbit;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;

    private MvcResult send(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", token);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(request).andReturn();
    }

    private static int code(MvcResult result) {
        return result.getResponse().getStatus();
    }

    private String id(MvcResult result) throws Exception {
        assertThat(code(result)).isEqualTo(201);
        return json.readTree(result.getResponse().getContentAsString()).get("id").asString();
    }

    private String drug(String name, int stock) throws Exception {
        return id(send(post("/api/pharmacy/drugs"), as("a1", "ADMIN"),
                "{\"name\":\"" + name + "\",\"unit\":\"viên\",\"stock\":" + stock + "}"));
    }

    private int stock(String drug) {
        return jdbc.sql("select stock from drug where id = ?::uuid").param(drug).query(Integer.class).single();
    }

    private UUID confirmed(String patient, String doctor) {
        var appointment = UUID.randomUUID();
        var body = "{\"appointmentId\":\"" + appointment + "\",\"patientId\":\"" + patient + "\",\"doctorId\":\""
                + doctor + "\",\"fee\":1}";
        rabbit.send("telehealth", "appointment.confirmed",
                MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
                        .setMessageId(UUID.randomUUID().toString()).setType("appointment.confirmed").build());
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc
                .sql("select count(*) from care_relation where appointment_id = ?").param(appointment)
                .query(Long.class).single() == 1);
        return appointment;
    }

    private MvcResult prescribe(UUID appointment, String doctor, String items) throws Exception {
        return send(post("/api/pharmacy/prescriptions"), as(doctor, "DOCTOR"),
                "{\"appointmentId\":\"" + appointment + "\",\"items\":[" + items + "]}");
    }

    private static String item(String drug, int quantity) {
        return "{\"drugId\":\"" + drug + "\",\"quantity\":" + quantity + ",\"dosage\":\"2 lần/ngày\"}";
    }

    private int dispense(String prescription) throws Exception {
        return code(send(post("/api/pharmacy/prescriptions/" + prescription + "/dispense"), as("n1", "NURSE"), null));
    }

    @Test
    void dispensingTakesStockExactlyOnce() throws Exception {
        var drug = drug("Paracetamol", 30);
        var appointment = confirmed("p1", "d1");
        var prescription = id(prescribe(appointment, "d1", item(drug, 10)));
        assertThat(stock(drug)).isEqualTo(30);
        assertThat(dispense(prescription)).isEqualTo(200);
        assertThat(dispense(prescription)).isEqualTo(409);
        assertThat(stock(drug)).isEqualTo(20);
    }

    @Test
    void notEnoughStockTakesNothing() throws Exception {
        var plenty = drug("Vitamin C", 100);
        var scarce = drug("Amoxicillin", 2);
        var prescription = id(prescribe(confirmed("p2", "d2"), "d2", item(plenty, 5) + "," + item(scarce, 3)));
        assertThat(dispense(prescription)).isEqualTo(409);
        assertThat(stock(plenty)).isEqualTo(100);
        assertThat(stock(scarce)).isEqualTo(2);
    }

    @Test
    void onlyTheTreatingDoctorPrescribes() throws Exception {
        var drug = drug("Ibuprofen", 5);
        var appointment = confirmed("p3", "d3");
        assertThat(code(prescribe(appointment, "d-other", item(drug, 1)))).isEqualTo(403);
        assertThat(code(prescribe(UUID.randomUUID(), "d3", item(drug, 1)))).isEqualTo(403);
        assertThat(code(prescribe(appointment, "d3", ""))).isEqualTo(400);
    }

    @Test
    void patientsSeeOnlyTheirOwnAndCannotTouchStock() throws Exception {
        var drug = drug("Loratadine", 5);
        prescribe(confirmed("p4", "d4"), "d4", item(drug, 1));
        var mine = send(get("/api/pharmacy/prescriptions/mine"), as("p4", "PATIENT"), null);
        assertThat(mine.getResponse().getContentAsString()).contains("Loratadine");
        var other = send(get("/api/pharmacy/prescriptions/mine"), as("p-other", "PATIENT"), null);
        assertThat(other.getResponse().getContentAsString()).isEqualTo("[]");
        assertThat(code(send(get("/api/pharmacy/prescriptions"), as("p4", "PATIENT"), null))).isEqualTo(403);
        assertThat(code(send(put("/api/pharmacy/drugs/" + drug + "/stock"), as("p4", "PATIENT"), "{\"add\":9}")))
                .isEqualTo(403);
    }

    private void release(UUID appointment, String patient, String doctor) throws Exception {
        var body = "{\"appointmentId\":\"" + appointment + "\",\"patientId\":\"" + patient + "\",\"doctorId\":\"" + doctor
                + "\",\"fee\":1}";
        rabbit.send("telehealth", "appointment.released",
                MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
                        .setMessageId(UUID.randomUUID().toString()).setType("appointment.released").build());
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc
                .sql("select count(*) from care_relation where appointment_id = ? and not active").param(appointment)
                .query(Long.class).single() == 1);
    }

    @Test
    void noPrescriptionForACancelledAppointment() throws Exception {
        var drug = drug("Cetirizine", 5);
        var appointment = confirmed("p5", "d5");
        release(appointment, "p5", "d5");
        assertThat(code(prescribe(appointment, "d5", item(drug, 1)))).isEqualTo(403);
    }

    @Test
    void restockingAddsToWhatIsThereNow() throws Exception {
        var drug = drug("Omeprazole", 50);
        dispense(id(prescribe(confirmed("p6", "d6"), "d6", item(drug, 10))));
        var path = "/api/pharmacy/drugs/" + drug + "/stock";
        assertThat(code(send(put(path), as("a1", "ADMIN"), "{\"add\":100}"))).isEqualTo(200);
        assertThat(stock(drug)).isEqualTo(140);
        assertThat(code(send(put(path), as("a1", "ADMIN"), "{\"add\":-500}"))).isEqualTo(409);
        assertThat(stock(drug)).isEqualTo(140);
    }

    private String text(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private String mine(String user, String role) throws Exception {
        return text(send(get("/api/pharmacy/prescriptions/mine"), as(user, role), null));
    }

    private long drafts(UUID appointment) {
        return jdbc.sql("select count(*) from prescription where appointment_id = ? and status = 'DRAFT'")
                .param(appointment).query(Long.class).single();
    }

    private long logged(String actor, String action, boolean allowed) {
        return jdbc.sql("select count(*) from access_log where actor = ? and action = ? and allowed = ?")
                .params(actor, action, allowed).query(Long.class).single();
    }

    @Test
    void aConfirmedVisitGetsADraftThatThePrescriptionFillsIn() throws Exception {
        var drug = drug("Salbutamol", 5);
        var appointment = confirmed("p7", "d7");
        await().atMost(Duration.ofSeconds(10)).until(() -> drafts(appointment) == 1);
        assertThat(mine("d7", "DOCTOR")).contains("DRAFT");
        assertThat(mine("p7", "PATIENT")).isEqualTo("[]");
        var issued = id(prescribe(appointment, "d7", item(drug, 1)));
        assertThat(drafts(appointment)).isZero();
        assertThat(mine("p7", "PATIENT")).contains(issued);
        assertThat(jdbc.sql("select count(*) from prescription where appointment_id = ?").param(appointment)
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void aCancelledVisitDropsItsDraft() throws Exception {
        var appointment = confirmed("p8", "d8");
        await().atMost(Duration.ofSeconds(10)).until(() -> drafts(appointment) == 1);
        release(appointment, "p8", "d8");
        await().atMost(Duration.ofSeconds(10)).until(() -> drafts(appointment) == 0);
    }

    @Test
    void everyLookAtAPrescriptionIsLogged() throws Exception {
        var drug = drug("Metformin", 9);
        var appointment = confirmed("p9", "d9");
        var issued = id(prescribe(appointment, "d9", item(drug, 1)));
        assertThat(logged("d9", "WRITE_PRESCRIPTION", true)).isEqualTo(1);
        assertThat(code(prescribe(appointment, "d-spy", item(drug, 1)))).isEqualTo(403);
        assertThat(logged("d-spy", "WRITE_PRESCRIPTION", false)).isEqualTo(1);
        mine("p9", "PATIENT");
        mine("p9", "PATIENT");
        assertThat(logged("p9", "READ_PRESCRIPTIONS", true)).isEqualTo(1);
        send(get("/api/pharmacy/prescriptions"), as("n9", "NURSE"), null);
        assertThat(logged("n9", "READ_PRESCRIPTIONS", true)).isPositive();
        assertThat(code(send(post("/api/pharmacy/prescriptions/" + issued + "/dispense"), as("p-x9", "PATIENT"), null)))
                .isEqualTo(403);
        assertThat(logged("p-x9", "DISPENSE", false)).isEqualTo(1);
        assertThat(dispense(issued)).isEqualTo(200);
        assertThat(logged("n1", "DISPENSE", true)).isPositive();
        assertThat(text(send(get("/api/pharmacy/audit"), as("a1", "ADMIN"), null))).contains("WRITE_PRESCRIPTION");
        assertThat(code(send(get("/api/pharmacy/audit"), as("d9", "DOCTOR"), null))).isEqualTo(403);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql("delete from access_log").update())
                .hasMessageContaining("append-only");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql("update access_log set actor = 'x'").update())
                .hasMessageContaining("append-only");
    }
}
