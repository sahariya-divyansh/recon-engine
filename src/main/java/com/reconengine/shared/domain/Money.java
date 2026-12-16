package com.reconengine.shared.domain;

import java.math.BigDecimal;

/**
 * An INR amount held as a whole number of paise. Floating point never touches money in this system:
 * parsing goes through {@link BigDecimal} and arithmetic is exact {@code long} arithmetic.
 */
public record Money(long paise) implements Comparable<Money> {

    public static final Money ZERO = new Money(0);

    private static final long BASIS_POINTS = 10_000;

    public static Money ofPaise(long paise) {
        return new Money(paise);
    }

    /** Parses a rupee amount such as {@code "1,234.50"}. More than two decimal places is an error, not a rounding. */
    public static Money parseRupees(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("amount is blank");
        }
        BigDecimal rupees = new BigDecimal(text.strip().replace(",", ""));
        if (rupees.scale() > 2) {
            throw new IllegalArgumentException("amount has more than two decimal places: " + text);
        }
        return new Money(rupees.movePointRight(2).longValueExact());
    }

    public Money plus(Money other) {
        return new Money(Math.addExact(paise, other.paise));
    }

    public Money minus(Money other) {
        return new Money(Math.subtractExact(paise, other.paise));
    }

    public Money times(long factor) {
        return new Money(Math.multiplyExact(paise, factor));
    }

    public Money negate() {
        return new Money(Math.negateExact(paise));
    }

    /** {@code bps} basis points of this amount, rounded half-up to the paisa. */
    public Money basisPoints(int bps) {
        if (bps < 0) {
            throw new IllegalArgumentException("basis points must not be negative");
        }
        long scaled = Math.multiplyExact(Math.abs(paise), bps);
        long rounded = (scaled + BASIS_POINTS / 2) / BASIS_POINTS;
        return new Money(paise < 0 ? -rounded : rounded);
    }

    public Money percent(int percent) {
        return basisPoints(Math.multiplyExact(percent, 100));
    }

    public boolean isZero() {
        return paise == 0;
    }

    public boolean isPositive() {
        return paise > 0;
    }

    public BigDecimal toRupees() {
        return BigDecimal.valueOf(paise, 2);
    }

    @Override
    public int compareTo(Money other) {
        return Long.compare(paise, other.paise);
    }

    @Override
    public String toString() {
        return "INR " + toRupees().toPlainString();
    }
}
