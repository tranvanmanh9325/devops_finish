package vn.telehealth.emr.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.TreeMap;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** AES-256-GCM with a key version in front, so keys can be rotated. */
@Component
public class FieldCipher {

    private static final SecureRandom RANDOM = new SecureRandom();
    private final TreeMap<Integer, SecretKeySpec> keys = new TreeMap<>();

    public FieldCipher(@Value("${app.crypto.keys}") String configured) {
        for (var entry : configured.split(",")) {
            if (entry.isBlank()) continue;
            var parts = entry.strip().split(":", 2);
            var key = Base64.getDecoder().decode(parts[1]);
            if (key.length != 32) throw new IllegalStateException("Each encryption key must be 32 bytes");
            keys.put(Integer.parseInt(parts[0]), new SecretKeySpec(key, "AES"));
        }
        if (keys.isEmpty()) throw new IllegalStateException("EMR_ENCRYPTION_KEYS is not set");
    }

    public String encrypt(String plain) {
        var iv = new byte[12];
        RANDOM.nextBytes(iv);
        var version = keys.lastKey();
        var sealed = run(Cipher.ENCRYPT_MODE, version, iv, plain.getBytes(StandardCharsets.UTF_8));
        var both = Arrays.copyOf(iv, iv.length + sealed.length);
        System.arraycopy(sealed, 0, both, iv.length, sealed.length);
        return "v" + version + ":" + Base64.getEncoder().encodeToString(both);
    }

    public String decrypt(String stored) {
        var colon = stored.indexOf(':');
        var version = Integer.parseInt(stored.substring(1, colon));
        var both = Base64.getDecoder().decode(stored.substring(colon + 1));
        var plain = run(Cipher.DECRYPT_MODE, version, Arrays.copyOf(both, 12),
                Arrays.copyOfRange(both, 12, both.length));
        return new String(plain, StandardCharsets.UTF_8);
    }

    private byte[] run(int mode, int version, byte[] iv, byte[] input) {
        var key = keys.get(version);
        if (key == null) throw new IllegalStateException("No encryption key with version " + version);
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, iv));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encrypted value cannot be processed", e);
        }
    }
}
