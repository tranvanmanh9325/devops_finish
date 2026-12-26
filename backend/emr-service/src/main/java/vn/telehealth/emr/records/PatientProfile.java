package vn.telehealth.emr.records;

import jakarta.persistence.*;
import java.time.LocalDate;
import vn.telehealth.emr.crypto.Encrypted;
import vn.telehealth.emr.crypto.EncryptedDate;

@Entity
@Table(name = "patient_profile")
class PatientProfile {

    @Id String patientId;
    @Convert(converter = Encrypted.class) String fullName;
    @Convert(converter = EncryptedDate.class) LocalDate dateOfBirth;
    @Convert(converter = Encrypted.class) String phone;
    @Convert(converter = Encrypted.class) String history;
}
