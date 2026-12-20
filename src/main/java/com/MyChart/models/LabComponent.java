package com.MyChart.models;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;

/**
 * One measured value of a lab result, such as "Hemoglobin 13.8 g/dL (13.5–17.5)".
 *
 * <p>The flag is worked out here, never typed in: {@code H} above the range, {@code L} below it, and
 * {@code A} for a non-numeric value the provider marked abnormal (such as "Positive").
 */
@Embeddable
public class LabComponent {
    @Column(nullable = false, length = 80)
    private String name;
    @Column(name = "result_value", nullable = false, length = 40)
    private String value;
    @Column(length = 20)
    private String unit;
    @Column(precision = 12, scale = 4)
    private BigDecimal low;
    @Column(precision = 12, scale = 4)
    private BigDecimal high;
    @Column(length = 1)
    private String flag;

    protected LabComponent() {}

    public LabComponent(String name, String value, String unit, BigDecimal low, BigDecimal high, boolean markedAbnormal) {
        this.name = name;
        this.value = value;
        this.unit = unit;
        this.low = low;
        this.high = high;
        this.flag = flagFor(value, low, high, markedAbnormal);
    }

    static String flagFor(String value, BigDecimal low, BigDecimal high, boolean markedAbnormal) {
        BigDecimal number = numeric(value);
        if (number != null) {
            if (low != null && number.compareTo(low) < 0) return "L";
            if (high != null && number.compareTo(high) > 0) return "H";
            return null;
        }
        return markedAbnormal ? "A" : null;
    }

    /** Reads "13.8" or "13,8"; anything else, such as "Negative" or "<0.5", is not a plain number. */
    public static BigDecimal numeric(String value) {
        if (value == null) return null;
        String trimmed = value.trim().replace(',', '.');
        if (!trimmed.matches("-?\\d+(\\.\\d+)?")) return null;
        return new BigDecimal(trimmed);
    }

    /** The reference range as people read it: "13.5–17.5", "< 200" or "> 40". */
    public String range() {
        if (low != null && high != null) return plain(low) + "–" + plain(high);
        if (high != null) return "< " + plain(high);
        if (low != null) return "> " + plain(low);
        return "";
    }

    private static String plain(BigDecimal number) {
        return number.stripTrailingZeros().toPlainString();
    }

    public String getName() { return name; }
    public String getValue() { return value; }
    public String getUnit() { return unit; }
    public BigDecimal getLow() { return low; }
    public BigDecimal getHigh() { return high; }
    public String getFlag() { return flag; }
}
