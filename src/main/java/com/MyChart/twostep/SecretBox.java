package com.MyChart.twostep;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts two-step secrets at rest with AES-256-GCM, so a copy of the database (or a backup) alone does not let
 * anyone generate sign-in codes. The key comes from {@code MYCHART_TWO_STEP_KEY} (32 random bytes, Base64).
 */
@Component
public class SecretBox {
    private static final Logger logger = LoggerFactory.getLogger(SecretBox.class);
    /** For developer machines only. Production refuses to start without its own key (ProductionReadiness). */
    private static final String LOCAL_KEY = "bG9jYWwtb25seS10d28tc3RlcC1rZXktMzItYnl0ZXM=";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecretKeySpec key;

    public SecretBox(@Value("${mychart.two-step.key:}") String configured, Environment environment) {
        String encoded = configured;
        if (encoded.isBlank()) {
            if (environment.acceptsProfiles(Profiles.of("prod | staging"))) {
                throw new IllegalStateException("Set MYCHART_TWO_STEP_KEY");
            }
            logger.warn("Using the built-in development key for two-step secrets. Set MYCHART_TWO_STEP_KEY in production.");
            encoded = LOCAL_KEY;
        }
        byte[] bytes = Base64.getDecoder().decode(encoded.trim());
        if (bytes.length != 32) throw new IllegalStateException("MYCHART_TWO_STEP_KEY must be 32 bytes, Base64 encoded");
        this.key = new SecretKeySpec(bytes, "AES");
    }

    public String seal(String plain) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String open(String sealed) {
        try {
            byte[] all = Base64.getDecoder().decode(sealed);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
            return new String(cipher.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Two-step secret could not be decrypted. Was MYCHART_TWO_STEP_KEY changed?", e);
        }
    }
}
