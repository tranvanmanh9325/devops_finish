package vn.telehealth.emr.records;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.telehealth.emr.crypto.FieldCipher;

/** Encrypts profile fields written before they were encrypted. A migration cannot: only the service has the key. */
@Configuration(proxyBeanMethods = false)
class ProfileBackfill {

    @Bean
    ApplicationRunner encryptStoredProfiles(JdbcClient jdbc, FieldCipher cipher) {
        return args -> {
            for (var column : new String[] {"full_name", "date_of_birth", "phone"}) {
                var plain = jdbc.sql("select patient_id, " + column + " as value from patient_profile where " + column
                        + " !~ '^v[0-9]+:'").query().listOfRows();
                for (var row : plain) {
                    jdbc.sql("update patient_profile set " + column + " = ? where patient_id = ?")
                            .params(cipher.encrypt((String) row.get("value")), row.get("patient_id")).update();
                }
            }
        };
    }
}
