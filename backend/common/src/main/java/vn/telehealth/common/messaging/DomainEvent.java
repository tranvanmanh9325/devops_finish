package vn.telehealth.common.messaging;

import java.util.UUID;

/** Identifiers and money only. Medical data never travels on the bus. */
public record DomainEvent(UUID appointmentId, String patientId, String doctorId, long fee) {

    public static final String HELD = "appointment.held";
    public static final String CONFIRMED = "appointment.confirmed";
    public static final String RELEASED = "appointment.released";
    public static final String PAID = "payment.succeeded";
    public static final String PAYMENT_FAILED = "payment.failed";
    public static final String REFUND_REQUESTED = "refund.requested";
}
