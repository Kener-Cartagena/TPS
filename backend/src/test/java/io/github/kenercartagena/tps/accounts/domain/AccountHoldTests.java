package io.github.kenercartagena.tps.accounts.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.shared.money.Money;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A hold is placed active and ends exactly once: captured or released. */
class AccountHoldTests {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    private static final Instant LATER = NOW.plusSeconds(5);

    @Test
    void aNewHoldIsActive() {
        AccountHold hold = hold("25.00");

        assertThat(hold.getStatus()).isEqualTo(HoldStatus.ACTIVE);
        assertThat(hold.getAmount()).isEqualTo(Money.of("25.00", Currency.HNL));
        assertThat(hold.getResolvedAt()).isNull();
    }

    @Test
    void aHoldIsCapturedOrReleasedOnlyOnce() {
        AccountHold captured = hold("25.00");
        AccountHold released = hold("25.00");

        captured.capture(LATER);
        released.release(LATER);

        assertThat(captured.getStatus()).isEqualTo(HoldStatus.CAPTURED);
        assertThat(released.getStatus()).isEqualTo(HoldStatus.RELEASED);
        assertThat(captured.getResolvedAt()).isEqualTo(LATER);
        assertThatThrownBy(() -> captured.release(LATER)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> released.capture(LATER)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aHoldIsPositive() {
        assertThatThrownBy(() -> hold("0.00")).isInstanceOf(IllegalArgumentException.class);
    }

    private static AccountHold hold(String amount) {
        return AccountHold.place(UUID.randomUUID(), UUID.randomUUID(), Money.of(amount, Currency.HNL), NOW);
    }
}
