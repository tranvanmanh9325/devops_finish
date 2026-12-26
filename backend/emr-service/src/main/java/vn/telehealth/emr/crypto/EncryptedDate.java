package vn.telehealth.emr.crypto;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.time.LocalDate;

/** A date stored as encrypted text. */
@Converter
public class EncryptedDate implements AttributeConverter<LocalDate, String> {

    private final FieldCipher cipher;

    public EncryptedDate(FieldCipher cipher) {
        this.cipher = cipher;
    }

    @Override
    public String convertToDatabaseColumn(LocalDate value) {
        return value == null ? null : cipher.encrypt(value.toString());
    }

    @Override
    public LocalDate convertToEntityAttribute(String stored) {
        return stored == null ? null : LocalDate.parse(cipher.decrypt(stored));
    }
}
