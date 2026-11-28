package com.mananivaas.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;

class TotpTest {
    /** RFC 6238 Appendix B, SHA-1 seed "12345678901234567890". */
    static final byte[] RFC_KEY = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test
    void matchesRfc6238TestVectors() {
        assertThat(Totp.code(RFC_KEY, Totp.step(59), 8)).isEqualTo("94287082");
        assertThat(Totp.code(RFC_KEY, Totp.step(1111111109), 8)).isEqualTo("07081804");
        assertThat(Totp.code(RFC_KEY, Totp.step(1111111111), 8)).isEqualTo("14050471");
        assertThat(Totp.code(RFC_KEY, Totp.step(1234567890), 8)).isEqualTo("89005924");
        assertThat(Totp.code(RFC_KEY, Totp.step(2000000000), 8)).isEqualTo("69279037");
        assertThat(Totp.code(RFC_KEY, Totp.step(20000000000L), 8)).isEqualTo("65353130");
    }

    @Test
    void base32RoundTripsAndMatchesRfc4648() {
        assertThat(Totp.base32("foobar".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6YTBOI");
        assertThat(new String(Totp.decodeBase32("mzxw 6ytb oi"), StandardCharsets.US_ASCII)).isEqualTo("foobar");
        String secret = Totp.newSecret();
        assertThat(secret).hasSize(32).matches("[A-Z2-7]+");
        assertThat(Totp.decodeBase32(secret)).hasSize(20);
        assertThatThrownBy(() -> Totp.decodeBase32("abc1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsOneStepOfDriftOnly() {
        String secret = Totp.base32(RFC_KEY);
        long t = 1234567890;
        String now = Totp.code(RFC_KEY, Totp.step(t), 6);
        assertThat(Totp.match(secret, now, t)).isEqualTo(Totp.step(t));
        assertThat(Totp.match(secret, now, t + 30)).isEqualTo(Totp.step(t)); // previous step still valid
        assertThat(Totp.match(secret, now, t - 30)).isEqualTo(Totp.step(t)); // device slightly behind
        assertThat(Totp.match(secret, now, t + 90)).isEqualTo(-1);
        assertThat(Totp.match(secret, "12345", t)).isEqualTo(-1);
        assertThat(Totp.match(secret, null, t)).isEqualTo(-1);
        assertThat(Totp.match(secret, "abcdef", t)).isEqualTo(-1);
    }

    @Test
    void otpauthUriHasStandardParameters() {
        String uri = Totp.otpauthUri("MyApartment", "admin@example.org", "JBSWY3DPEHPK3PXP");
        assertThat(uri).isEqualTo("otpauth://totp/MyApartment:admin%40example.org?secret=JBSWY3DPEHPK3PXP&issuer=MyApartment"
                + "&algorithm=SHA1&digits=6&period=30");
    }

    @Test
    void secretBoxEncryptsWithFreshIvAndDetectsTampering() {
        String key = Base64.getEncoder().encodeToString(new byte[32]);
        SecretBox box = new SecretBox(new MfaProperties(true, key, null, null, null));
        String a = box.seal("JBSWY3DPEHPK3PXP");
        String b = box.seal("JBSWY3DPEHPK3PXP");
        assertThat(a).isNotEqualTo(b).doesNotContain("JBSWY3DP");
        assertThat(box.open(a)).isEqualTo("JBSWY3DPEHPK3PXP");
        byte[] raw = Base64.getDecoder().decode(a);
        raw[raw.length - 1] ^= 1;
        assertThatThrownBy(() -> box.open(Base64.getEncoder().encodeToString(raw))).isInstanceOf(IllegalStateException.class);
        String otherKey = Base64.getEncoder().encodeToString(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
                17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32});
        assertThatThrownBy(() -> new SecretBox(new MfaProperties(true, otherKey, null, null, null)).open(a))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SecretBox(new MfaProperties(true, "c2hvcnQ=", null, null, null)))
                .isInstanceOf(IllegalStateException.class);
    }
}
