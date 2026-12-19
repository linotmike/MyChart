package com.MyChart.utils;

import com.MyChart.exceptions.BadRequestException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PatientIdentifiersTest {

    @ParameterizedTest
    @CsvSource({
            "'0911 23 45 67', +251911234567",
            "0711234567, +251711234567",
            "911234567, +251911234567",
            "251911234567, +251911234567",
            "+251-911-234-567, +251911234567",
            "'+1 (202) 555-0100', +12025550100"
    })
    void phoneNumbersAreStoredInE164(String raw, String expected) {
        assertEquals(expected, PatientIdentifiers.phoneNumber(raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0111234567", "+251111234567", "12345", "call me"})
    void landlinesAndMalformedPhoneNumbersAreRejected(String raw) {
        assertThrows(BadRequestException.class, () -> PatientIdentifiers.phoneNumber(raw));
    }

    @ParameterizedTest
    @CsvSource({"'1234 5678 9012', 123456789012", "1234-5678-9012, 123456789012"})
    void faydaNumbersIgnoreSpacesAndHyphens(String raw, String expected) {
        assertEquals(expected, PatientIdentifiers.nationalId(raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345678901", "1234567890123", "12345678901a"})
    void faydaNumbersMustBeTwelveDigits(String raw) {
        assertThrows(BadRequestException.class, () -> PatientIdentifiers.nationalId(raw));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void blankMeansNotProvided(String raw) {
        assertNull(PatientIdentifiers.nationalId(raw));
        assertNull(PatientIdentifiers.phoneNumber(raw));
    }
}
