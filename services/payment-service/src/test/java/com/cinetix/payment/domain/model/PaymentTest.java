package com.cinetix.payment.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentTest {

    @Test
    void fail_movesPendingToFailed() {
        Payment p = pending();
        p.fail("card declined");
        assertThat(p.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(p.getFailureReason()).isEqualTo("card declined");
    }

    @Test
    void fail_refusesCompletedPayment() {
        Payment p = pending();
        p.complete("tx-1");
        assertThatThrownBy(() -> p.fail("late failure")).isInstanceOf(IllegalStateException.class);
        assertThat(p.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
    }

    @Test
    void initiate_keepsTheDeadlineBookingGave() {
        // B-45: the session used to live a fixed 15 min, outliving the 10 min booking.
        Instant deadline = Instant.parse("2026-12-24T10:09:00Z");
        Payment p = Payment.initiate(UUID.randomUUID(), UUID.randomUUID(), 100_000, "VND",
            PaymentMethod.VNPAY, "VNPAY", "/mock-psp", "key", deadline);

        assertThat(p.getExpiresAt()).isEqualTo(deadline);
        assertThat(p.isExpired(deadline.minusSeconds(1))).isFalse();
        assertThat(p.isExpired(deadline.plusSeconds(1))).isTrue();
    }

    @Test
    void cancel_closesAPendingPayment_once() {
        Payment p = pending();

        assertThat(p.cancel("Cancelled by customer")).isTrue();
        assertThat(p.getStatus()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(p.cancel("again")).isFalse();
        assertThat(p.getStatus()).isEqualTo(PaymentStatus.CANCELLED);
    }

    @Test
    void cancel_refusesAPaymentThatIsNoLongerPending() {
        Payment completed = pending();
        completed.complete("tx-1");
        assertThatThrownBy(() -> completed.cancel("too late")).isInstanceOf(IllegalStateException.class);

        Payment failed = pending();
        failed.fail("declined");
        assertThatThrownBy(() -> failed.cancel("too late")).isInstanceOf(IllegalStateException.class);
        assertThat(failed.getStatus()).isEqualTo(PaymentStatus.FAILED);
    }

    static Payment pending() {
        return Payment.initiate(UUID.randomUUID(), UUID.randomUUID(), 100_000, "VND",
            PaymentMethod.VNPAY, "VNPAY", "/mock-psp", "key", Instant.now().plusSeconds(540));
    }
}
