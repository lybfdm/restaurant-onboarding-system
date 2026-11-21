package com.onboardingdesk.checklist;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Parses the Deal's free-text taxRate. Rule (BRIEF.md): ignore spaces at either end and one trailing '%'; what's left
 * must be a plain decimal number. A number above 0 and below 1 is a fraction (0.08875 means 8.875%).
 */
public final class TaxRate {
    private static final Pattern PLAIN_DECIMAL = Pattern.compile("\\d+(\\.\\d+)?|\\.\\d+");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private TaxRate() {
    }

    /** The rate as a percent, or empty when the text is not a plain decimal number. */
    public static Optional<BigDecimal> percent(String text) {
        if (text == null) return Optional.empty();
        String s = text.strip();
        if (s.endsWith("%")) s = s.substring(0, s.length() - 1);
        if (!PLAIN_DECIMAL.matcher(s).matches()) return Optional.empty();
        BigDecimal value = new BigDecimal(s);
        if (value.signum() > 0 && value.compareTo(BigDecimal.ONE) < 0) value = value.multiply(HUNDRED);
        return Optional.of(value.stripTrailingZeros());
    }

    /** True when the percent is from 2 to 15, both included. */
    public static boolean plausible(BigDecimal percent) {
        return percent.compareTo(BigDecimal.valueOf(2)) >= 0 && percent.compareTo(BigDecimal.valueOf(15)) <= 0;
    }

    public static String format(BigDecimal percent) {
        return percent.toPlainString() + "%";
    }
}
