package com.reconengine.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MoneyTest {

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {"1,234.50|123450", "0.01|1", "100|10000", "  7.5 |750", "99999999.99|9999999999"})
    void parsesRupeesExactly(String text, long paise) {
        assertThat(Money.parseRupees(text).paise()).isEqualTo(paise);
    }

    @ParameterizedTest
    @CsvSource({"1.005", "abc", "''"})
    void rejectsAmountsThatCannotBeRepresentedExactly(String text) {
        assertThatThrownBy(() -> Money.parseRupees(text)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({
        "10000, 150, 150", // 1.5% of 100.00 = 1.50
        "333, 150, 5", //     4.995 paise rounds half-up to 5
        "100, 30, 0", //      0.3 paise rounds to 0
        "-10000, 150, -150"
    })
    void basisPointsRoundHalfUp(long paise, int bps, long expected) {
        assertThat(Money.ofPaise(paise).basisPoints(bps).paise()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"150, 27", "5, 1", "2, 0"})
    void gstIsEighteenPercent(long mdrPaise, long gstPaise) {
        assertThat(Money.ofPaise(mdrPaise).percent(18).paise()).isEqualTo(gstPaise);
    }

    @org.junit.jupiter.api.Test
    void overflowIsAnErrorNotAWrapAround() {
        assertThatThrownBy(() -> Money.ofPaise(Long.MAX_VALUE).plus(Money.ofPaise(1)))
                .isInstanceOf(ArithmeticException.class);
    }
}
