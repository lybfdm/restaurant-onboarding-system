package com.onboardingdesk.checklist;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaxRateTest {

    private static String pct(String text) {
        return TaxRate.percent(text).map(BigDecimal::toPlainString).orElse("invalid");
    }

    @Test
    void plainNumbersArePercents() {
        assertEquals("8.875", pct("8.875"));
        assertEquals("6", pct("6"));
        assertEquals("15", pct("15"));
        assertEquals("16", pct("16"));
    }

    @Test
    void ignoresSpacesAtEitherEndAndOneTrailingPercent() {
        assertEquals("9.5", pct(" 9.5 "));
        assertEquals("10.25", pct("10.25%"));
        assertEquals("7.5", pct(" 7.5% "));
    }

    @Test
    void fractionsBetweenZeroAndOneArePercentOfOne() {
        assertEquals("8.875", pct("0.08875"));
        assertEquals("9.25", pct("0.0925"));
        assertEquals("50", pct(".5"));
    }

    @Test
    void oneAndZeroAreNotFractions() {
        assertEquals("1", pct("1"));
        assertEquals("1.0825", pct("1.0825"));
        assertEquals("0", pct("0"));
    }

    @Test
    void anythingElseIsNotANumber() {
        for (String s : new String[]{"TBD", "", "   ", "see notes", "8.875%%", "%", "-5", "+5", "8,875", "8.", "1e1", "8 %", "8.875 7", null}) {
            assertEquals(Optional.empty(), TaxRate.percent(s), "\"" + s + "\"");
        }
    }

    @Test
    void plausibleFromTwoToFifteenInclusive() {
        assertTrue(TaxRate.plausible(new BigDecimal("2")));
        assertTrue(TaxRate.plausible(new BigDecimal("15")));
        assertTrue(TaxRate.plausible(new BigDecimal("8.875")));
        assertFalse(TaxRate.plausible(new BigDecimal("1.99")));
        assertFalse(TaxRate.plausible(new BigDecimal("15.01")));
        assertFalse(TaxRate.plausible(new BigDecimal("0")));
    }
}
