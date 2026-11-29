package com.MyChart.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher();

    @Test
    void hashesUseUniqueSaltsAndVerifyOnlyTheCorrectPassword() {
        String first = hasher.hash("synthetic example password");
        String second = hasher.hash("synthetic example password");

        assertTrue(first.startsWith("{bcrypt}"));
        assertNotEquals(first, second);
        assertTrue(hasher.matches("synthetic example password", first));
        assertFalse(hasher.matches("incorrect password", first));
    }

    @Test
    void rejectsBlankAndOverlongPasswordsIncludingMultibyteCharacters() {
        assertThrows(IllegalArgumentException.class, () -> hasher.hash(" "));
        assertThrows(IllegalArgumentException.class, () -> hasher.hash("a".repeat(73)));
        assertThrows(IllegalArgumentException.class, () -> hasher.hash("\u00e9".repeat(37)));
        String encoded = hasher.hash("a".repeat(72));
        assertFalse(hasher.matches("a".repeat(73), encoded));
    }
}
