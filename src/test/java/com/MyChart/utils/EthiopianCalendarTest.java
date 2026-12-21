package com.MyChart.utils;

import com.MyChart.utils.EthiopianCalendar.EthiopianDate;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EthiopianCalendarTest {
    @Test
    void convertsKnownDates() {
        assertEquals(new EthiopianDate(2017, 1, 1), EthiopianCalendar.of(LocalDate.of(2024, 9, 11)));   // New Year
        assertEquals(new EthiopianDate(2016, 1, 1), EthiopianCalendar.of(LocalDate.of(2023, 9, 12)));   // New Year after a leap year
        assertEquals(new EthiopianDate(2015, 13, 6), EthiopianCalendar.of(LocalDate.of(2023, 9, 11)));  // Pagume 6, leap year
        assertEquals(new EthiopianDate(2016, 4, 28), EthiopianCalendar.of(LocalDate.of(2024, 1, 7)));   // Genna (Christmas)
        assertEquals(new EthiopianDate(2015, 5, 11), EthiopianCalendar.of(LocalDate.of(2023, 1, 19)));  // Timket
        assertEquals(new EthiopianDate(2018, 1, 1), EthiopianCalendar.of(LocalDate.of(2025, 9, 11)));
        assertEquals("ታኅሣሥ 12 ቀን 2019 ዓ.ም.", EthiopianCalendar.amharicDate(LocalDate.of(2026, 12, 21)));
    }

    @Test
    void countsClockHoursFromSixInTheMorning() {
        assertEquals("ጠዋት 3:30", EthiopianCalendar.amharicTime(LocalTime.of(9, 30)));
        assertEquals("ጠዋት 12:00", EthiopianCalendar.amharicTime(LocalTime.of(6, 0)));
        assertEquals("ከሰዓት 8:15", EthiopianCalendar.amharicTime(LocalTime.of(14, 15)));
        assertEquals("ምሽት 1:00", EthiopianCalendar.amharicTime(LocalTime.of(19, 0)));
        assertEquals("ሌሊት 6:00", EthiopianCalendar.amharicTime(LocalTime.of(0, 0)));
    }
}
