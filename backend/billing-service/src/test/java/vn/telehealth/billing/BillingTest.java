package vn.telehealth.billing;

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
import vn.telehealth.common.test.Containers;
import vn.telehealth.common.test.TestTokens;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestTokens.class, Containers.class})
class BillingTest {

    @Autowired MockMvc mvc;
    @Autowired RabbitTemplate rabbit;
    @Autowired JdbcClient jdbc;

    private void event(String type, UUID appointment, String patient, long fee) {
        var body = "{\"appointmentId\":\"" + appointment + "\",\"patientId\":\"" + patient
                + "\",\"doctorId\":\"d\",\"fee\":" + fee + "}";
        rabbit.send("telehealth", type, MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
                .setMessageId(UUID.randomUUID().toString()).setType(type).build());
    }

    private String status(UUID appointment) {
        return jdbc.sql("select status from invoice where appointment_id = ?").param(appointment)
                .query(String.class).optional().orElse("NONE");
    }

    private void awaitStatus(UUID appointment, String expected) {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(
                () -> assertThat(status(appointment)).isEqualTo(expected));
    }

    private UUID invoice(String patient, long fee) {
        var id = UUID.randomUUID();
        event("appointment.held", id, patient, fee);
        awaitStatus(id, "UNPAID");
        return id;
    }

    private int pay(UUID id, String patient, boolean success) throws Exception {
        return mvc.perform(post("/api/billing/invoices/" + id + "/pay").header("Authorization", as(patient, "PATIENT"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"success\":" + success + "}"))
                .andReturn().getResponse().getStatus();
    }

    private long events(String type, UUID id) {
        return jdbc.sql("select count(*) from outbox where type = ? and payload like ?")
                .params(type, "%" + id + "%").query(Long.class).single();
    }

    @Test
    void insuranceReducesTheAmount() throws Exception {
        var put = mvc.perform(put("/api/billing/insurance/p-bhyt").header("Authorization", as("n1", "NURSE"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"cardNumber\":\"DN123\",\"percent\":80}"))
                .andReturn().getResponse().getStatus();
        assertThat(put).isEqualTo(200);
        var id = invoice("p-bhyt", 200_000);
        assertThat(jdbc.sql("select amount from invoice where appointment_id = ?").param(id)
                .query(Long.class).single()).isEqualTo(40_000);
    }

    @Test
    void onlyStaffSetInsurance() throws Exception {
        var result = mvc.perform(put("/api/billing/insurance/p1").header("Authorization", as("p1", "PATIENT"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"cardNumber\":\"X\",\"percent\":100}"))
                .andReturn().getResponse().getStatus();
        assertThat(result).isEqualTo(403);
    }

    @Test
    void anInvoiceIsPaidOnlyOnceAndOnlyByItsPatient() throws Exception {
        var id = invoice("p-pay", 150_000);
        assertThat(pay(id, "p-intruder", true)).isEqualTo(404);
        assertThat(pay(id, "p-pay", true)).isEqualTo(200);
        assertThat(pay(id, "p-pay", true)).isEqualTo(409);
        assertThat(status(id)).isEqualTo("PAID");
        assertThat(events("payment.succeeded", id)).isEqualTo(1);
    }

    @Test
    void aDeclinedPaymentIsReported() throws Exception {
        var id = invoice("p-decline", 100_000);
        assertThat(pay(id, "p-decline", false)).isEqualTo(200);
        assertThat(status(id)).isEqualTo("FAILED");
        assertThat(events("payment.failed", id)).isEqualTo(1);
    }

    @Test
    void releasedVoidsAnUnpaidInvoiceAndRefundRequestRefundsAPaidOne() throws Exception {
        var unpaid = invoice("p-void", 100_000);
        event("appointment.released", unpaid, "p-void", 100_000);
        awaitStatus(unpaid, "VOID");
        assertThat(pay(unpaid, "p-void", true)).isEqualTo(409);

        var paid = invoice("p-refund", 100_000);
        pay(paid, "p-refund", true);
        event("refund.requested", paid, "p-refund", 100_000);
        awaitStatus(paid, "REFUNDED");
    }

    @Test
    void insuranceEnteredAtReceptionAppliesToTheUnpaidInvoice() throws Exception {
        var id = invoice("p-new", 200_000);
        mvc.perform(put("/api/billing/insurance/p-new").header("Authorization", as("n1", "NURSE"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"cardNumber\":\"DN9\",\"percent\":50}"));
        assertThat(jdbc.sql("select amount from invoice where appointment_id = ?").param(id)
                .query(Long.class).single()).isEqualTo(100_000);
    }

    private int insure(String patient, String body) throws Exception {
        return mvc.perform(put("/api/billing/insurance/" + patient).header("Authorization", as("n1", "NURSE"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getStatus();
    }

    private String insuranceOn(UUID id) {
        return jdbc.sql("select coalesce(insurance_type, 'NONE') from invoice where appointment_id = ?").param(id)
                .query(String.class).single();
    }

    @Test
    void theInvoiceNamesTheInsuranceItApplied() throws Exception {
        assertThat(insuranceOn(invoice("p-none", 100_000))).isEqualTo("NONE");
        assertThat(insure("p-tn", "{\"type\":\"BHTN\",\"cardNumber\":\"TN1\",\"percent\":30}")).isEqualTo(200);
        var id = invoice("p-tn", 100_000);
        assertThat(insuranceOn(id)).isEqualTo("BHTN");
        assertThat(insure("p-tn", "{\"cardNumber\":\"YT1\",\"percent\":80}")).isEqualTo(200);
        assertThat(insuranceOn(id)).isEqualTo("BHYT");
        var mine = mvc.perform(get("/api/billing/invoices/mine").header("Authorization", as("p-tn", "PATIENT")))
                .andReturn().getResponse().getContentAsString();
        assertThat(mine).contains("\"insuranceType\":\"BHYT\"");
        assertThat(insure("p-tn", "{\"type\":\"XYZ\",\"cardNumber\":\"1\",\"percent\":10}")).isEqualTo(400);
    }
}
