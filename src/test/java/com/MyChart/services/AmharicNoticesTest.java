package com.MyChart.services;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Patients who chose Amharic get their alerts in Amharic; names stay as they are; anything unknown stays English. */
class AmharicNoticesTest {
    @Test
    void translatesKnownAlertsAndKeepsNames() {
        assertEquals("አዲስ ሂሳብ ተዘጋጅቷል።", AmharicNotices.of("A new bill is ready."));
        assertEquals("ክፍያዎ 150.00 ብር ደርሶናል። የደረሰኝ ቁጥርዎ MC-2026-000123 ነው።",
                AmharicNotices.of("We received your payment of ETB 150.00. Your receipt number is MC-2026-000123."));
        assertEquals("ክፍያው ደርሷል - ደረሰኝ MC-2026-000123", AmharicNotices.of("Payment received - receipt MC-2026-000123"));
        assertEquals("መድኃኒትዎ በAbay Pharmacy ዝግጁ ነው", AmharicNotices.of("Your medicine is ready at Abay Pharmacy"));
        assertEquals("Abay Pharmacy Metformin መሙላት አይችልም፦ Out of stock። በMyChart ወደ ሌላ ፋርማሲ መላክ ይችላሉ።",
                AmharicNotices.of("Abay Pharmacy can't fill Metformin: Out of stock. You can send it to another pharmacy in MyChart."));
        assertEquals("በBole Family Hospital ተመዝግበዋል", AmharicNotices.of("Registered at Bole Family Hospital"));
        assertEquals("Something new happened.", AmharicNotices.of("Something new happened."));
        assertEquals("ሐኪምዎ አዲስ የምርመራ ውጤት ልከዋል።", SmsService.amharicHeadline("Your doctor released a new test result."));
    }
}
