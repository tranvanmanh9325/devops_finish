package vn.telehealth.emr.records;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import vn.telehealth.common.test.TestTokens;
import vn.telehealth.emr.TestDatabase;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestTokens.class, TestDatabase.class})
class RecordsTest {

    @Autowired MockMvc mvc;
    @Autowired RabbitTemplate rabbit;
    @Autowired JdbcClient jdbc;

    private MvcResult send(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", token).header("X-Real-IP", "203.0.113.7");
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(request).andReturn();
    }

    private static int code(MvcResult result) {
        return result.getResponse().getStatus();
    }

    private static String text(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** Confirms an appointment between the two, the way appointment-service announces it. */
    private UUID confirmed(String patient, String doctor) {
        var id = UUID.randomUUID();
        var body = "{\"appointmentId\":\"" + id + "\",\"patientId\":\"" + patient + "\",\"doctorId\":\"" + doctor
                + "\",\"fee\":1}";
        rabbit.send("telehealth", "appointment.confirmed",
                MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
                        .setMessageId(UUID.randomUUID().toString()).setType("appointment.confirmed").build());
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc
                .sql("select count(*) from care_relation where appointment_id = ?").param(id)
                .query(Long.class).single() == 1);
        return id;
    }

    private void writeRecord(UUID appointment, String doctor) throws Exception {
        var result = send(post("/api/emr/records"), as(doctor, "DOCTOR"), "{\"appointmentId\":\"" + appointment
                + "\",\"diagnosis\":\"Viêm họng cấp\",\"notes\":\"Nghỉ ngơi\",\"results\":\"\"}");
        assertThat(code(result)).isEqualTo(201);
    }

    private long logged(String actor, String action, boolean allowed) {
        return jdbc.sql("""
                        select count(*) from access_log
                        where actor = ? and action = ? and allowed = ? and ip = '203.0.113.7'""")
                .params(actor, action, allowed).query(Long.class).single();
    }

    @Test
    void medicalTextIsEncryptedInTheDatabaseAndReadableThroughTheApi() throws Exception {
        var appointment = confirmed("p-enc", "d-enc");
        writeRecord(appointment, "d-enc");

        var stored = jdbc.sql("select diagnosis from medical_record where appointment_id = ?")
                .param(appointment).query(String.class).single();
        assertThat(stored).startsWith("v1:").doesNotContain("họng");

        var read = send(get("/api/emr/patients/p-enc/records"), as("p-enc", "PATIENT"), null);
        assertThat(text(read)).contains("Viêm họng cấp");
        assertThat(logged("p-enc", "READ_RECORDS", true)).isEqualTo(1);
        assertThat(logged("d-enc", "WRITE_RECORD", true)).isEqualTo(1);
    }

    @Test
    void personalDetailsAreEncryptedInTheDatabaseAndReadableThroughTheApi() throws Exception {
        send(put("/api/emr/patients/p-pii"), as("p-pii", "PATIENT"),
                "{\"fullName\":\"Trần Thị B\",\"dateOfBirth\":\"1990-05-17\",\"phone\":\"0912345678\"}");

        var stored = jdbc.sql("select full_name, date_of_birth::text as born, phone from patient_profile "
                + "where patient_id = 'p-pii'").query().singleRow();
        assertThat(stored.values()).allSatisfy(v -> assertThat((String) v).startsWith("v1:"));

        assertThat(text(send(get("/api/emr/patients/p-pii"), as("p-pii", "PATIENT"), null)))
                .contains("Trần Thị B", "1990-05-17", "0912345678");
    }

    @Autowired org.springframework.context.ApplicationContext context;

    @Test
    void profilesStoredBeforeEncryptionAreEncryptedAtStartup() throws Exception {
        jdbc.sql("insert into patient_profile(patient_id, full_name, date_of_birth, phone) "
                + "values ('p-old', 'Lê Văn C', '1985-01-02', null)").update();

        context.getBean("encryptStoredProfiles", org.springframework.boot.ApplicationRunner.class).run(null);

        var stored = jdbc.sql("select full_name, date_of_birth, phone from patient_profile where patient_id = 'p-old'")
                .query().singleRow();
        assertThat((String) stored.get("full_name")).startsWith("v1:");
        assertThat((String) stored.get("date_of_birth")).startsWith("v1:");
        assertThat(stored.get("phone")).isNull();
        assertThat(text(send(get("/api/emr/patients/p-old"), as("p-old", "PATIENT"), null)))
                .contains("Lê Văn C", "1985-01-02");
    }

    @Test
    void onlyThePatientAndTheirDoctorReadRecords() throws Exception {
        writeRecord(confirmed("p-own", "d-own"), "d-own");
        assertThat(code(send(get("/api/emr/patients/p-own/records"), as("d-own", "DOCTOR"), null))).isEqualTo(200);
        for (var token : new String[] {as("p-x", "PATIENT"), as("d-x", "DOCTOR"), as("n-x", "NURSE"),
                as("a-x", "ADMIN")}) {
            var result = send(get("/api/emr/patients/p-own/records"), token, null);
            assertThat(code(result)).isEqualTo(403);
            assertThat(text(result)).doesNotContain("họng");
        }
        assertThat(logged("d-x", "READ_RECORDS", false)).isEqualTo(1);
    }

    @Test
    void aDoctorCannotWriteForSomeoneElsesAppointment() throws Exception {
        var appointment = confirmed("p-w", "d-w");
        var result = send(post("/api/emr/records"), as("d-other", "DOCTOR"),
                "{\"appointmentId\":\"" + appointment + "\",\"diagnosis\":\"x\"}");
        assertThat(code(result)).isEqualTo(403);
    }

    @Test
    void aNurseSeesAdministrativeDataOnlyAndCannotEraseHistory() throws Exception {
        confirmed("p-adm", "d-adm");
        send(put("/api/emr/patients/p-adm"), as("p-adm", "PATIENT"),
                "{\"fullName\":\"An\",\"phone\":\"0900\",\"history\":\"Dị ứng penicillin\"}");
        var seen = send(get("/api/emr/patients/p-adm"), as("n1", "NURSE"), null);
        assertThat(code(seen)).isEqualTo(200);
        assertThat(text(seen)).contains("\"fullName\":\"An\"").doesNotContain("penicillin");

        send(put("/api/emr/patients/p-adm"), as("n1", "NURSE"), "{\"fullName\":\"An B\",\"history\":\"\"}");
        var full = send(get("/api/emr/patients/p-adm"), as("d-adm", "DOCTOR"), null);
        assertThat(text(full)).contains("An B").contains("penicillin");
        assertThat(code(send(get("/api/emr/patients/p-adm"), as("a1", "ADMIN"), null))).isEqualTo(403);
    }

    @Test
    void vitalsBelongToTheAppointmentsPatient() throws Exception {
        var appointment = confirmed("p-v", "d-v");
        var path = "/api/emr/appointments/" + appointment + "/vitals";
        var body = "{\"data\":\"HA 120/80\"}";
        assertThat(code(send(put(path), as("p-v", "PATIENT"), body))).isEqualTo(403);
        assertThat(code(send(put(path), as("n1", "NURSE"), body))).isEqualTo(200);
        assertThat(text(send(get("/api/emr/patients/p-v/records"), as("d-v", "DOCTOR"), null)))
                .contains("HA 120/80");
        assertThat(jdbc.sql("select data from vitals").query(String.class).list())
                .allSatisfy(v -> assertThat(v).doesNotContain("120/80"));
    }

    @Test
    void theAuditLogCannotBeRewrittenEvenByTheService() throws Exception {
        send(get("/api/emr/patients/p-log/records"), as("p-log", "PATIENT"), null);
        assertThatThrownBy(() -> jdbc.sql("delete from access_log").update())
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> jdbc.sql("update access_log set actor = 'x'").update())
                .hasMessageContaining("permission denied");
        var audit = send(get("/api/emr/audit?patientId=p-log"), as("a1", "ADMIN"), null);
        assertThat(text(audit)).contains("READ_RECORDS");
        assertThat(code(send(get("/api/emr/audit"), as("d1", "DOCTOR"), null))).isEqualTo(403);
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
    void aCancelledAppointmentNoLongerOpensTheChart() throws Exception {
        writeRecord(confirmed("p-c", "d-first"), "d-first");
        var cancelled = confirmed("p-c", "d-gone");
        release(cancelled, "p-c", "d-gone");
        assertThat(code(send(get("/api/emr/patients/p-c/records"), as("d-gone", "DOCTOR"), null))).isEqualTo(403);
        assertThat(code(send(get("/api/emr/patients/p-c"), as("d-gone", "DOCTOR"), null))).isEqualTo(403);
        assertThat(code(send(post("/api/emr/records"), as("d-gone", "DOCTOR"),
                "{\"appointmentId\":\"" + cancelled + "\",\"diagnosis\":\"x\"}"))).isNotEqualTo(201);
        assertThat(code(send(get("/api/emr/patients/p-c/records"), as("d-first", "DOCTOR"), null))).isEqualTo(200);
    }

    @Test
    void refusedWritesAreLoggedToo() throws Exception {
        var appointment = confirmed("p-ref", "d-ref");
        var body = "{\"appointmentId\":\"" + appointment + "\",\"diagnosis\":\"x\"}";
        assertThat(code(send(post("/api/emr/records"), as("p-ref", "PATIENT"), body))).isEqualTo(403);
        assertThat(logged("p-ref", "WRITE_RECORD", false)).isEqualTo(1);
        release(appointment, "p-ref", "d-ref");
        assertThat(code(send(post("/api/emr/records"), as("d-ref", "DOCTOR"), body))).isEqualTo(404);
        assertThat(logged("d-ref", "WRITE_RECORD", false)).isEqualTo(1);
    }
}
