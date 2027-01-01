package com.MyChart.services;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Amharic for the alerts patients get by email and text, for patients who chose Amharic. Names of hospitals,
 * pharmacies and medicines stay as they are. Anything not listed is sent in English rather than not at all.
 */
public final class AmharicNotices {
    private AmharicNotices() {}

    private static final Map<String, String> EXACT = Map.ofEntries(
            Map.entry("A new test result is ready", "አዲስ የምርመራ ውጤት ዝግጁ ነው"),
            Map.entry("You have a new bill", "አዲስ ሂሳብ አለዎት"),
            Map.entry("Refund recorded", "ተመላሽ ገንዘብ ተመዝግቧል"),
            Map.entry("Your refill request was answered", "የመድኃኒት እድሳት ጥያቄዎ ተመልሷል"),
            Map.entry("You have a new message in MyChart Ethiopia", "በMyChart ኢትዮጵያ አዲስ መልዕክት አለዎት"),
            Map.entry("Your correction request was answered", "የእርማት ጥያቄዎ ተመልሷል"),
            Map.entry("About closing your MyChart account", "የMyChart መለያዎን ስለመዝጋት"),
            Map.entry("Your MyChart account is closed", "የMyChart መለያዎ ተዘግቷል"),
            Map.entry("Your care team sent you a message.", "የሕክምና ቡድንዎ መልዕክት ልኮልዎታል።"),
            Map.entry("Your doctor answered your refill request.", "ሐኪምዎ የመድኃኒት እድሳት ጥያቄዎን መልሰዋል።"),
            Map.entry("Your doctor released a new test result.", "ሐኪምዎ አዲስ የምርመራ ውጤት ልከዋል።"),
            Map.entry("A new bill is ready.", "አዲስ ሂሳብ ተዘጋጅቷል።"),
            Map.entry("Your record was corrected.", "መዝገብዎ ታርሟል።"),
            Map.entry("Your doctor answered your correction request.", "ሐኪምዎ የእርማት ጥያቄዎን መልሰዋል።"),
            Map.entry("MyChart answered your request to close your account.", "MyChart መለያዎን ለመዝጋት ላቀረቡት ጥያቄ መልስ ሰጥቷል።"),
            Map.entry("Your MyChart account is closed. Your hospitals keep your medical records; ask them for copies.",
                    "የMyChart መለያዎ ተዘግቷል። ሆስፒታሎችዎ የሕክምና መዝገብዎን ይይዛሉ፤ ቅጂ ከእነርሱ ይጠይቁ።"));

    private record Rule(Pattern pattern, Function<Matcher, String> amharic) {}

    private static Rule rule(String regex, Function<Matcher, String> amharic) {
        return new Rule(Pattern.compile(regex, Pattern.DOTALL), amharic);
    }

    private static final List<Rule> RULES = List.of(
            rule("Payment received - receipt (\\S+)", m -> "ክፍያው ደርሷል - ደረሰኝ " + m.group(1)),
            rule("We received your payment of ETB (\\S+)\\. Your receipt number is (\\S+)\\.",
                    m -> "ክፍያዎ " + m.group(1) + " ብር ደርሶናል። የደረሰኝ ቁጥርዎ " + m.group(2) + " ነው።"),
            rule("A refund of ETB (\\S+) was recorded for you\\.", m -> "የ" + m.group(1) + " ብር ተመላሽ ገንዘብ ተመዝግቦልዎታል።"),
            rule("Update from (.+)", m -> "ከ" + m.group(1) + " የመጣ ማሳወቂያ"),
            rule("(.+) answered your request\\.", m -> m.group(1) + " ጥያቄዎን መልሷል።"),
            rule("A new test result from (.+) is ready\\.", m -> "ከ" + m.group(1) + " አዲስ የምርመራ ውጤት ዝግጁ ነው።"),
            rule("Registered at (.+)", m -> "በ" + m.group(1) + " ተመዝግበዋል"),
            rule("You were registered at (.+)\\. Its front desk can now book your visits and bill you there\\.",
                    m -> "በ" + m.group(1) + " ተመዝግበዋል። የእንግዳ መቀበያው አሁን ቀጠሮ ሊያስይዝልዎና እዚያ ሂሳብ ሊያወጣልዎ ይችላል።"),
            rule("Prescription sent to (.+)", m -> "ማዘዣው ወደ " + m.group(1) + " ተልኳል"),
            rule("(.+) was sent to (.+) \\((\\S+)\\)\\. We'll tell you when they reply\\.",
                    m -> m.group(1) + " ወደ " + m.group(2) + " (" + m.group(3) + ") ተልኳል። ሲመልሱ እናሳውቅዎታለን።"),
            rule("(.+) accepted your prescription", m -> m.group(1) + " ማዘዣዎን ተቀብሏል"),
            rule("(.+) will prepare (.+)\\. Price: (.+)\\. Pay now in MyChart under Billing, or at the pharmacy\\. We'll tell you when it's ready\\.",
                    m -> m.group(1) + " " + m.group(2) + " ያዘጋጃል። ዋጋ፦ " + m.group(3) + "። አሁን በMyChart ክፍያዎች ውስጥ ወይም በፋርማሲው ይክፈሉ። ሲዘጋጅ እናሳውቅዎታለን።"),
            rule("(.+) will prepare (.+)\\. Price: (.+), paid at the pharmacy\\. We'll tell you when it's ready\\.",
                    m -> m.group(1) + " " + m.group(2) + " ያዘጋጃል። ዋጋ፦ " + m.group(3) + "፣ በፋርማሲው ይከፈላል። ሲዘጋጅ እናሳውቅዎታለን።"),
            rule("(.+) can't fill your prescription", m -> m.group(1) + " ማዘዣዎን መሙላት አይችልም"),
            rule("(.+) can't fill (.+?): (.+)\\. You can send it to another pharmacy in MyChart\\.",
                    m -> m.group(1) + " " + m.group(2) + " መሙላት አይችልም፦ " + m.group(3) + "። በMyChart ወደ ሌላ ፋርማሲ መላክ ይችላሉ።"),
            rule("Your medicine is ready at (.+)", m -> "መድኃኒትዎ በ" + m.group(1) + " ዝግጁ ነው"),
            rule("(.+) is ready to pick up\\. Show your pickup code from MyChart and your ID at the pharmacy\\.",
                    m -> m.group(1) + " ለመውሰድ ዝግጁ ነው። በፋርማሲው የMyChart የመረከቢያ ኮድዎንና መታወቂያዎን ያሳዩ።"));

    /** The Amharic for an English subject or headline, or the English itself when there is none. */
    public static String of(String english) {
        if (english == null) return null;
        String exact = EXACT.get(english);
        if (exact != null) return exact;
        for (Rule r : RULES) {
            Matcher m = r.pattern().matcher(english);
            if (m.matches()) return r.amharic().apply(m);
        }
        return english;
    }
}
