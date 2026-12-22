package vn.telehealth.emr.records;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import vn.telehealth.emr.crypto.Encrypted;

@Entity
@Table(name = "medical_record")
class MedicalRecord {

    @Id UUID id;
    UUID appointmentId;
    String patientId;
    String doctorId;
    @Convert(converter = Encrypted.class) String diagnosis;
    @Convert(converter = Encrypted.class) String notes;
    @Convert(converter = Encrypted.class) String results;
    Instant createdAt;
}
