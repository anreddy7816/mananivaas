package com.mananivaas.identity;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/** AES-256-GCM for small secrets at rest (TOTP seeds). Output: Base64(version byte | 12-byte IV | ciphertext+tag). */
@Component
public class SecretBox {
    private static final byte VERSION = 1;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecretKeySpec key;

    public SecretBox(MfaProperties props) {
        if (props.encryptionKey() == null || props.encryptionKey().isBlank()) {
            throw new IllegalStateException("app.mfa.encryption-key is required (Base64 of 32 random bytes)");
        }
        byte[] raw = Base64.getDecoder().decode(props.encryptionKey().trim());
        if (raw.length != 32) {
            throw new IllegalStateException("app.mfa.encryption-key must decode to exactly 32 bytes");
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    public String seal(String plain) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(1 + iv.length + ct.length).put(VERSION).put(iv).put(ct).array());
        } catch (Exception e) {
            throw new IllegalStateException("encryption failed", e);
        }
    }

    public String open(String sealed) {
        try {
            ByteBuffer b = ByteBuffer.wrap(Base64.getDecoder().decode(sealed));
            if (b.get() != VERSION) {
                throw new IllegalStateException("unknown secret format");
            }
            byte[] iv = new byte[12];
            b.get(iv);
            byte[] ct = new byte[b.remaining()];
            b.get(ct);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("decryption failed", e);
        }
    }
}
