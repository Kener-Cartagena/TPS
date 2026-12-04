package io.github.kenercartagena.tps.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The arithmetic of {@link Money}, checked against thousands of generated amounts rather
 * than a few examples (those are in {@link MoneyTests}): exact, no rounding, no mixing of
 * currencies, whatever the amounts.
 *
 * <p>Each property draws one currency for all its amounts. Amounts have up to 15 integer
 * digits, so sums of three of them stay within the 17 digits money allows.
 */
class MoneyPropertyTests {

    private static final BigDecimal LIMIT = new BigDecimal("999999999999999.99");

    @Property
    void additionIsCommutativeAndAssociative(@ForAll Currency currency, @ForAll("amounts") BigDecimal x,
            @ForAll("amounts") BigDecimal y, @ForAll("amounts") BigDecimal z) {
        Money a = Money.of(x, currency);
        Money b = Money.of(y, currency);
        Money c = Money.of(z, currency);

        assertThat(a.plus(b)).isEqualTo(b.plus(a));
        assertThat(a.plus(b).plus(c)).isEqualTo(a.plus(b.plus(c)));
    }

    /** Nothing is created or lost: taking back what was added gives the amount back. */
    @Property
    void subtractingWhatWasAddedGivesTheAmountBack(@ForAll Currency currency, @ForAll("amounts") BigDecimal x,
            @ForAll("amounts") BigDecimal y) {
        Money a = Money.of(x, currency);
        Money b = Money.of(y, currency);

        assertThat(a.plus(b).minus(b)).isEqualTo(a);
        assertThat(a.minus(a).isZero()).isTrue();
        assertThat(a.plus(a.negate()).isZero()).isTrue();
    }

    @Property
    void resultsAlwaysHaveTheScaleOfTheCurrency(@ForAll Currency currency, @ForAll("amounts") BigDecimal x,
            @ForAll("amounts") BigDecimal y) {
        Money a = Money.of(x, currency);
        Money b = Money.of(y, currency);
        int minorUnits = currency.minorUnits();

        assertThat(a.amount().scale()).isEqualTo(minorUnits);
        assertThat(a.plus(b).amount().scale()).isEqualTo(minorUnits);
        assertThat(a.minus(b).amount().scale()).isEqualTo(minorUnits);
        assertThat(a.negate().amount().scale()).isEqualTo(minorUnits);
    }

    /** Ordering, equality and sign agree with the exact decimal value. */
    @Property
    void comparisonAgreesWithTheDecimalValue(@ForAll Currency currency, @ForAll("amounts") BigDecimal x,
            @ForAll("amounts") BigDecimal y) {
        Money a = Money.of(x, currency);
        Money b = Money.of(y, currency);

        assertThat(Integer.signum(a.compareTo(b))).isEqualTo(x.compareTo(y));
        assertThat(a.equals(b)).isEqualTo(x.compareTo(y) == 0);
        assertThat(a.isPositive()).isEqualTo(x.signum() > 0);
        assertThat(a.isNegative()).isEqualTo(x.signum() < 0);
    }

    /** The plain string the API returns reads back as the same money. */
    @Property
    void thePlainStringReadsBackAsTheSameMoney(@ForAll Currency currency, @ForAll("amounts") BigDecimal x) {
        Money a = Money.of(x, currency);

        assertThat(Money.of(a.toPlainString(), currency)).isEqualTo(a);
    }

    /** Rounding would create or lose money silently: a third decimal is always refused. */
    @Property
    void aThirdDecimalIsRejectedNeverRounded(@ForAll Currency currency, @ForAll("amounts") BigDecimal x,
            @ForAll @IntRange(min = 1, max = 9) int thousandths) {
        BigDecimal tooPrecise = x.add(BigDecimal.valueOf(thousandths, 3));

        assertThatThrownBy(() -> Money.of(tooPrecise, currency))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Property
    void currenciesNeverMix(@ForAll Currency currency, @ForAll("amounts") BigDecimal x,
            @ForAll("amounts") BigDecimal y) {
        Money a = Money.of(x, currency);
        Money other = Money.of(y, currency == Currency.HNL ? Currency.USD : Currency.HNL);

        assertThatThrownBy(() -> a.plus(other)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> a.minus(other)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> a.compareTo(other)).isInstanceOf(IllegalArgumentException.class);
    }

    /** Amounts with up to two decimals, positive and negative. */
    @Provide
    Arbitrary<BigDecimal> amounts() {
        return Arbitraries.bigDecimals().between(LIMIT.negate(), LIMIT).ofScale(2);
    }
}
