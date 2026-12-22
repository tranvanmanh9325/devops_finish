package vn.telehealth.emr.records;

import jakarta.persistence.*;
import java.time.LocalDate;
import vn.telehealth.emr.crypto.Encrypted;

@Entity
@Table(name = "patient_profile")
class PatientProfile {

    @Id String patientId;
    String fullName;
    LocalDate dateOfBirth;
    String phone;
    @Convert(converter = Encrypted.class) String history;
}
