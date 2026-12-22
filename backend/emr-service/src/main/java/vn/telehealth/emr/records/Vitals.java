package vn.telehealth.emr.records;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import vn.telehealth.emr.crypto.Encrypted;

@Entity
@Table(name = "vitals")
class Vitals {

    @Id UUID appointmentId;
    String patientId;
    String nurseId;
    @Convert(converter = Encrypted.class) String data;
    Instant recordedAt;
}
