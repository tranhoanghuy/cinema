package com.cinetix.booking.domain.port.outbound;

import com.cinetix.booking.domain.model.valueobject.*;
import com.cinetix.common.domain.valueobject.Money;

import java.time.Instant;
import java.util.function.Consumer;

public interface PaymentPort {

    /** {@code expiresAt}: when the PSP session must close, derived from the booking's expiry (B-45). */
    PaymentResult initiatePayment(BookingId bookingId, CustomerId customerId,
                                   Money amount, String method, Instant expiresAt);

    /** Closes a pending payment session (B-22). Throws if payment-service refuses or cannot be reached. */
    void cancelPayment(PaymentId paymentId, BookingId bookingId, String reason);

    /** Refunds {@code amount} of a completed payment. Throws if the payment service rejects it. */
    void refundPayment(PaymentId paymentId, BookingId bookingId, Money amount, String reason);

    sealed interface PaymentResult permits PaymentResult.Success, PaymentResult.Failure {
        record Success(String paymentId, String paymentUrl, String pspProvider)
            implements PaymentResult {}
        record Failure(String errorCode, String message)
            implements PaymentResult {}

        static PaymentResult success(String paymentId, String paymentUrl, String psp) {
            return new Success(paymentId, paymentUrl, psp);
        }
        static PaymentResult failure(String code, String message) {
            return new Failure(code, message);
        }

        default void ifSuccessOrElse(Consumer<Success> onSuccess, Consumer<Failure> onFailure) {
            if (this instanceof Success s) onSuccess.accept(s);
            else if (this instanceof Failure f) onFailure.accept(f);
        }
    }
}
