package com.MyChart.twostep;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class TotpTest {
    // RFC 6238 appendix B, SHA-1 secret "12345678901234567890". The RFC lists 8 digits; apps use the last 6.
    private static final String RFC_SECRET = Totp.base32("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    @Test
    void matchesTheRfcTestVectors() {
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", RFC_SECRET);
        assertEquals("287082", Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(59))));
        assertEquals("081804", Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(1111111109))));
        assertEquals("050471", Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(1111111111))));
        assertEquals("005924", Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(1234567890))));
    }

    @Test
    void acceptsOneStepOfClockDriftAndEachCodeOnlyOnce() {
        Instant now = Instant.ofEpochSecond(1234567890);
        long step = Totp.step(now);
        assertEquals(step, Totp.match(RFC_SECRET, "005924", now, 0).getAsLong());
        assertEquals(step - 1, Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, step - 1), now, 0).getAsLong());
        assertEquals(step + 1, Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, step + 1), now, 0).getAsLong());
        assertTrue(Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, step - 2), now, 0).isEmpty());
        assertTrue(Totp.match(RFC_SECRET, "005924", now, step).isEmpty(), "a used code must not work again");
        assertEquals(step, Totp.match(RFC_SECRET, "005 924", now, 0).getAsLong());
        assertTrue(Totp.match(RFC_SECRET, "12345", now, 0).isEmpty());
        assertTrue(Totp.match(RFC_SECRET, null, now, 0).isEmpty());
    }

    @Test
    void newSecretsRoundTripAndBuildAnAppLink() {
        String secret = Totp.newSecret();
        assertEquals(32, secret.length());
        assertEquals(20, Totp.decodeBase32(secret).length);
        assertEquals("otpauth://totp/MyChart%20Ethiopia:dr%40clinic.et?secret=" + secret
                        + "&issuer=MyChart%20Ethiopia&algorithm=SHA1&digits=6&period=30",
                Totp.uri("MyChart Ethiopia", "dr@clinic.et", secret));
    }

    @Test
    void recoveryCodesForgiveCaseSpacesAndDashes() {
        assertEquals("abcde-fghjk", TwoStepService.normalizeRecovery("ABCDE FGHJK"));
        assertEquals("abcde-fghjk", TwoStepService.normalizeRecovery("abcdefghjk"));
        assertNull(TwoStepService.normalizeRecovery("123456"));
        assertNull(TwoStepService.normalizeRecovery("abcde-fghj0"), "0 is not in the alphabet");
    }
}
