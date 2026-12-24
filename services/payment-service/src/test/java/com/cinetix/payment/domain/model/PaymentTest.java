package com.cinetix.payment.domain.model;

import org.junit.jupiter.api.Test;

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

    static Payment pending() {
        return Payment.initiate(UUID.randomUUID(), UUID.randomUUID(), 100_000, "VND",
            PaymentMethod.VNPAY, "VNPAY", "/mock-psp", "key", 15);
    }
}
