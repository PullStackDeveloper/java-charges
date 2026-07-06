package com.taller.charges;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

/**
 * Currency-aware money validation and normalization (BUG-4).
 *
 * <p>Monetary amounts are {@link BigDecimal} (never {@code double}) so decimal values are
 * exact. Amounts are validated against the currency's minor units and normalized to that
 * scale, giving one canonical representation for storage, comparison, and output.
 */
final class Money {

    private Money() {}

    /** Returns the ISO-4217 currency for {@code code}, or rejects an unknown code. */
    static Currency currencyOf(String code) {
        try {
            return Currency.getInstance(code);
        } catch (IllegalArgumentException e) {
            throw new InvalidMoneyException("Unknown currency: " + code);
        }
    }

    /**
     * Validates that {@code amount} fits the currency's minor units and returns it at
     * exactly that scale. Rejects amounts with more decimal places than the currency
     * allows (e.g. 12.999 USD) rather than silently rounding a payment.
     */
    static BigDecimal normalize(BigDecimal amount, String currencyCode) {
        int fractionDigits = currencyOf(currencyCode).getDefaultFractionDigits();
        if (fractionDigits < 0) {
            fractionDigits = 2; // currencies with no defined minor unit (e.g. XXX)
        }
        if (amount.scale() > fractionDigits) {
            throw new InvalidMoneyException(
                    "amount has more decimal places than " + currencyCode
                            + " permits (max " + fractionDigits + ")");
        }
        // scale() <= fractionDigits here, so this only pads with zeros — never rounds.
        return amount.setScale(fractionDigits, RoundingMode.HALF_EVEN);
    }
}
