package vn.telehealth.emr.crypto;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Spring creates this converter, so it gets the key ring injected. */
@Converter
public class Encrypted implements AttributeConverter<String, String> {

    private final FieldCipher cipher;

    public Encrypted(FieldCipher cipher) {
        this.cipher = cipher;
    }

    @Override
    public String convertToDatabaseColumn(String value) {
        return value == null ? null : cipher.encrypt(value);
    }

    @Override
    public String convertToEntityAttribute(String stored) {
        return stored == null ? null : cipher.decrypt(stored);
    }
}
