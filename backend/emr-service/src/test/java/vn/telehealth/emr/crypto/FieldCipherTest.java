package vn.telehealth.emr.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class FieldCipherTest {

    private static final String K1 = "1:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String K2 = "2:ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=";

    @Test
    void afterRotationOldValuesStillDecryptAndNewOnesUseTheNewKey() {
        var old = new FieldCipher(K1).encrypt("bí mật");
        var rotated = new FieldCipher(K1 + "," + K2);
        assertThat(rotated.decrypt(old)).isEqualTo("bí mật");
        assertThat(rotated.encrypt("bí mật")).startsWith("v2:");
    }

    @Test
    void sameTextEncryptsDifferentlyAndTamperingIsDetected() {
        var cipher = new FieldCipher(K1);
        var one = cipher.encrypt("x");
        assertThat(cipher.encrypt("x")).isNotEqualTo(one);
        var chars = one.toCharArray();
        chars[8] = chars[8] == 'A' ? 'B' : 'A';
        assertThatThrownBy(() -> cipher.decrypt(new String(chars))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refusesToStartWithoutAKey() {
        assertThatThrownBy(() -> new FieldCipher("")).isInstanceOf(IllegalStateException.class);
    }
}
