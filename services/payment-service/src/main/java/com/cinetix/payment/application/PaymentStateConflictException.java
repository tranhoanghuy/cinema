package com.cinetix.payment.application;

/** The PSP reported an outcome that contradicts the payment's final state. Mapped to 409. */
public class PaymentStateConflictException extends RuntimeException {
    public PaymentStateConflictException(String message) {
        super(message);
    }
}
