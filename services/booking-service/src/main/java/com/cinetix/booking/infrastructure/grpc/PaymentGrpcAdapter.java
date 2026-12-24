package com.cinetix.booking.infrastructure.grpc;

import com.cinetix.booking.domain.model.valueobject.BookingId;
import com.cinetix.booking.domain.model.valueobject.CustomerId;
import com.cinetix.booking.domain.model.valueobject.PaymentId;
import com.cinetix.booking.domain.port.outbound.PaymentPort;
import com.cinetix.common.domain.valueobject.Money;
import com.cinetix.grpc.payment.v1.CancelPaymentRequest;
import com.cinetix.grpc.payment.v1.CancelPaymentResponse;
import com.cinetix.grpc.payment.v1.InitiatePaymentRequest;
import com.cinetix.grpc.payment.v1.InitiatePaymentResponse;
import com.cinetix.grpc.payment.v1.InitiatePaymentSuccess;
import com.cinetix.grpc.payment.v1.PaymentServiceGrpc;
import com.cinetix.grpc.payment.v1.RefundPaymentRequest;
import com.cinetix.grpc.payment.v1.RefundPaymentResponse;
import com.google.protobuf.Timestamp;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

@Component
@Slf4j
public class PaymentGrpcAdapter implements PaymentPort {

    @GrpcClient("payment-service")
    private PaymentServiceGrpc.PaymentServiceBlockingStub stub;

    private static final long DEADLINE_MS = 5000L;

    @Override
    @CircuitBreaker(name = "payment-service", fallbackMethod = "initiatePaymentFallback")
    public PaymentResult initiatePayment(BookingId bookingId, CustomerId customerId,
                                         Money amount, String method, Instant expiresAt) {
        com.cinetix.grpc.common.v1.Money protoMoney = com.cinetix.grpc.common.v1.Money.newBuilder()
                .setAmountMinorUnits(amount.toLong())
                .setCurrency("VND")
                .build();

        InitiatePaymentRequest request = InitiatePaymentRequest.newBuilder()
                .setBookingId(bookingId.toString())
                .setCustomerId(customerId.toString())
                .setAmount(protoMoney)
                .setMethod(method)
                .setIdempotencyKey(bookingId + "-pay")
                .setExpiresAt(Timestamp.newBuilder()
                        .setSeconds(expiresAt.getEpochSecond()).setNanos(expiresAt.getNano()).build())
                .build();

        InitiatePaymentResponse response = stub
                .withDeadlineAfter(DEADLINE_MS, TimeUnit.MILLISECONDS)
                .initiatePayment(request);

        if (response.hasSuccess()) {
            InitiatePaymentSuccess success = response.getSuccess();
            return PaymentResult.success(
                    success.getPaymentId(),
                    success.getPaymentUrl(),
                    success.getPspProvider());
        } else {
            return PaymentResult.failure(
                    response.getError().getCode(),
                    response.getError().getMessage());
        }
    }

    public PaymentPort.PaymentResult initiatePaymentFallback(BookingId bookingId,
                                                              CustomerId customerId,
                                                              Money amount, String method,
                                                              Instant expiresAt, Throwable ex) {
        log.error("initiatePayment circuit breaker fallback: {}", ex.getMessage());
        return PaymentPort.PaymentResult.failure("PAYMENT_SERVICE_UNAVAILABLE",
                "Payment service unavailable");
    }

    @Override
    public void cancelPayment(PaymentId paymentId, BookingId bookingId, String reason) {
        CancelPaymentResponse response = stub
                .withDeadlineAfter(DEADLINE_MS, TimeUnit.MILLISECONDS)
                .cancelPayment(CancelPaymentRequest.newBuilder()
                        .setPaymentId(paymentId.toString())
                        .setReason(reason)
                        .build());
        if (!response.getSuccess()) {
            throw new IllegalStateException("Cancel rejected for payment " + paymentId + " of booking " + bookingId
                    + ": " + response.getError().getCode() + " - " + response.getError().getMessage());
        }
    }

    @Override
    public void refundPayment(PaymentId paymentId, BookingId bookingId, Money amount, String reason) {
        RefundPaymentRequest request = RefundPaymentRequest.newBuilder()
                .setPaymentId(paymentId.toString())
                .setBookingId(bookingId.toString())
                .setRefundAmount(com.cinetix.grpc.common.v1.Money.newBuilder()
                        .setAmountMinorUnits(amount.toLong())
                        .setCurrency("VND")
                        .build())
                .setReason(reason)
                .setIdempotencyKey(paymentId + "-refund")
                .build();

        RefundPaymentResponse response = stub
                .withDeadlineAfter(DEADLINE_MS, TimeUnit.MILLISECONDS)
                .refundPayment(request);

        if (!response.hasSuccess()) {
            // Surface the failure: the caller decides how to compensate (never swallow a failed refund).
            throw new IllegalStateException("Refund rejected for payment " + paymentId + ": "
                    + response.getError().getCode() + " - " + response.getError().getMessage());
        }
    }
}
