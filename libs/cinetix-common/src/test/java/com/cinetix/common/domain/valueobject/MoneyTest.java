package com.cinetix.common.domain.valueobject;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Currency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyTest {

    @Test
    void ofVnd_createsVndAmount() {
        Money money = Money.ofVnd(150_000);

        assertThat(money.toLong()).isEqualTo(150_000);
        assertThat(money.currency()).isEqualTo(Currency.getInstance("VND"));
    }

    @Test
    void rejectsNegativeAmount() {
        assertThatThrownBy(() -> Money.ofVnd(-1))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("negative");
    }

    @Test
    void rejectsNullParts() {
        assertThatThrownBy(() -> new Money(null, Currency.getInstance("VND")))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Money(BigDecimal.ONE, null))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    void add_sumsSameCurrency() {
        assertThat(Money.ofVnd(100_000).add(Money.ofVnd(25_000))).isEqualTo(Money.ofVnd(125_000));
    }

    @Test
    void subtract_returnsDifference() {
        assertThat(Money.ofVnd(100_000).subtract(Money.ofVnd(25_000))).isEqualTo(Money.ofVnd(75_000));
    }

    @Test
    void subtract_toZero_isAllowed() {
        assertThat(Money.ofVnd(100_000).subtract(Money.ofVnd(100_000)).toLong()).isZero();
    }

    @Test
    void subtract_belowZero_isRejected() {
        assertThatThrownBy(() -> Money.ofVnd(10_000).subtract(Money.ofVnd(10_001)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void operationsAcrossCurrencies_areRejected() {
        Money vnd = Money.ofVnd(100);
        Money usd = Money.of(100, "USD");

        assertThatThrownBy(() -> vnd.add(usd)).hasMessageContaining("Currency mismatch");
        assertThatThrownBy(() -> vnd.subtract(usd)).hasMessageContaining("Currency mismatch");
        assertThatThrownBy(() -> vnd.isGreaterThan(usd)).hasMessageContaining("Currency mismatch");
    }

    @Test
    void isGreaterThan_comparesAmounts() {
        assertThat(Money.ofVnd(2).isGreaterThan(Money.ofVnd(1))).isTrue();
        assertThat(Money.ofVnd(1).isGreaterThan(Money.ofVnd(1))).isFalse();
    }

    @Test
    void isImmutable_operationsReturnNewInstances() {
        Money original = Money.ofVnd(100);

        original.add(Money.ofVnd(50));

        assertThat(original.toLong()).isEqualTo(100);
    }
}
