package com.MyChart.utils;

import com.MyChart.exceptions.BadRequestException;

import java.util.regex.Pattern;

/**
 * Normalizes patient identifiers so the same person always matches the same stored value.
 * Blank input means "not provided" and returns null.
 */
public final class PatientIdentifiers {
    private static final Pattern SEPARATORS = Pattern.compile("[\\s-]");
    private static final Pattern FAYDA_NUMBER = Pattern.compile("\\d{12}");
    private static final Pattern ETHIOPIAN_MOBILE = Pattern.compile("[79]\\d{8}");
    private static final Pattern E164 = Pattern.compile("\\+[1-9]\\d{7,14}");

    private PatientIdentifiers() {}

    /** A Fayda number is 12 digits; spaces and hyphens are ignored. */
    public static String nationalId(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String digits = SEPARATORS.matcher(raw.trim()).replaceAll("");
        if (!FAYDA_NUMBER.matcher(digits).matches()) {
            throw new BadRequestException("National ID must be a 12-digit Fayda number");
        }
        return digits;
    }

    /**
     * Ethiopian mobiles are accepted as 09.../07..., 9.../7..., 2519... or +2519... and stored as
     * +2519XXXXXXXX or +2517XXXXXXXX. Other countries must already be in +E.164 form.
     */
    public static String phoneNumber(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = SEPARATORS.matcher(raw.trim()).replaceAll("").replace("(", "").replace(")", "");
        String local = null;
        if (value.startsWith("+251")) local = value.substring(4);
        else if (value.startsWith("251") && value.length() == 12) local = value.substring(3);
        else if (value.startsWith("0") && value.length() == 10) local = value.substring(1);
        else if (value.length() == 9) local = value;
        if (local != null) {
            if (!ETHIOPIAN_MOBILE.matcher(local).matches()) {
                throw new BadRequestException("Phone number must be an Ethiopian mobile number or +E.164");
            }
            return "+251" + local;
        }
        if (!E164.matcher(value).matches()) {
            throw new BadRequestException("Phone number must be an Ethiopian mobile number or +E.164");
        }
        return value;
    }
}
