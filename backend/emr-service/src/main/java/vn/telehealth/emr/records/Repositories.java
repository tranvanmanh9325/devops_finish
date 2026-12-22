package vn.telehealth.emr.records;

import java.util.List;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** Only the operations the service needs: nothing here can delete. */
interface ProfileRepository extends Repository<PatientProfile, String> {
    java.util.Optional<PatientProfile> findById(String patientId);
    PatientProfile save(PatientProfile profile);
}

interface RecordRepository extends Repository<MedicalRecord, UUID> {
    List<MedicalRecord> findByPatientIdOrderByCreatedAtDesc(String patientId);
    MedicalRecord save(MedicalRecord record);
}

interface VitalsRepository extends Repository<Vitals, UUID> {
    List<Vitals> findByPatientIdOrderByRecordedAtDesc(String patientId);
    Vitals save(Vitals vitals);
}
