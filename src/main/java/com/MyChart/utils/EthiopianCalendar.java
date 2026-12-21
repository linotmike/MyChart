package com.MyChart.utils;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.JulianFields;

/**
 * Ethiopian (Ge'ez) calendar dates and Ethiopian clock times, as written in Amharic.
 *
 * <p>The Ethiopian year has 12 months of 30 days and a 13th month (Pagume) of 5 or 6 days, and starts on
 * 11 or 12 September. The Ethiopian clock counts hours from 6 in the morning, so 9:30 am is "3:30 in the morning".
 */
public final class EthiopianCalendar {
    /** Julian day number of the Amete Mihret epoch. */
    private static final long EPOCH = 1723856;
    private static final String[] MONTHS = {"መስከረም", "ጥቅምት", "ኅዳር", "ታኅሣሥ", "ጥር", "የካቲት", "መጋቢት", "ሚያዝያ",
            "ግንቦት", "ሰኔ", "ሐምሌ", "ነሐሴ", "ጳጉሜ"};

    private EthiopianCalendar() {}

    public record EthiopianDate(int year, int month, int day) {
    }

    public static EthiopianDate of(LocalDate date) {
        long jdn = date.getLong(JulianFields.JULIAN_DAY);
        long r = Math.floorMod(jdn - EPOCH, 1461);
        long n = r % 365 + 365 * (r / 1460);
        long year = 4 * Math.floorDiv(jdn - EPOCH, 1461) + r / 365 - r / 1460;
        return new EthiopianDate((int) year, (int) (n / 30 + 1), (int) (n % 30 + 1));
    }

    /** For example "ታኅሣሥ 12 ቀን 2019 ዓ.ም." */
    public static String amharicDate(LocalDate date) {
        EthiopianDate ethiopian = of(date);
        return MONTHS[ethiopian.month() - 1] + " " + ethiopian.day() + " ቀን " + ethiopian.year() + " ዓ.ም.";
    }

    /** For example "ጠዋት 3:30" for 09:30. */
    public static String amharicTime(LocalTime time) {
        int hour = time.getHour();
        String part = hour >= 6 && hour < 12 ? "ጠዋት" : hour >= 12 && hour < 18 ? "ከሰዓት" : hour >= 18 ? "ምሽት" : "ሌሊት";
        int ethiopianHour = Math.floorMod(hour - 6, 12);
        if (ethiopianHour == 0) ethiopianHour = 12;
        return part + " " + ethiopianHour + ":" + String.format("%02d", time.getMinute());
    }
}
