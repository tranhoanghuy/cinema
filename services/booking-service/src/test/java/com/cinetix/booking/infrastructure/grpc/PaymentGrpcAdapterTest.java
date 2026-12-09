package com.cinetix.booking.infrastructure.grpc;

import com.cinetix.booking.domain.model.valueobject.BookingId;
import com.cinetix.booking.domain.model.valueobject.PaymentId;
import com.cinetix.common.domain.valueobject.Money;
import com.cinetix.grpc.common.v1.Error;
import com.cinetix.grpc.payment.v1.PaymentServiceGrpc;
import com.cinetix.grpc.payment.v1.RefundPaymentRequest;
import com.cinetix.grpc.payment.v1.RefundPaymentResponse;
import com.cinetix.grpc.payment.v1.RefundPaymentSuccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** B-03: refund requests must carry booking id + amount, and failures must surface. */
class PaymentGrpcAdapterTest {

    private PaymentServiceGrpc.PaymentServiceBlockingStub stub;
    private PaymentGrpcAdapter adapter;

    @BeforeEach
    void setUp() {
        stub = mock(PaymentServiceGrpc.PaymentServiceBlockingStub.class);
        when(stub.withDeadlineAfter(anyLong(), any(TimeUnit.class))).thenReturn(stub);
        adapter = new PaymentGrpcAdapter();
        ReflectionTestUtils.setField(adapter, "stub", stub);
    }

    @Test
    void refundPayment_sendsBookingIdAmountReasonAndIdempotencyKey() {
        PaymentId paymentId = PaymentId.of(UUID.randomUUID().toString());
        BookingId bookingId = BookingId.of(UUID.randomUUID());
        when(stub.refundPayment(any())).thenReturn(RefundPaymentResponse.newBuilder()
            .setSuccess(RefundPaymentSuccess.newBuilder().setRefundId("r-1").setStatus("COMPLETED")).build());

        adapter.refundPayment(paymentId, bookingId, Money.ofVnd(150_000), "Seat confirmation failed");

        var captor = ArgumentCaptor.forClass(RefundPaymentRequest.class);
        verify(stub).refundPayment(captor.capture());
        RefundPaymentRequest req = captor.getValue();
        assertThat(req.getPaymentId()).isEqualTo(paymentId.toString());
        assertThat(req.getBookingId()).isEqualTo(bookingId.toString());
        assertThat(req.getRefundAmount().getAmountMinorUnits()).isEqualTo(150_000);
        assertThat(req.getRefundAmount().getCurrency()).isEqualTo("VND");
        assertThat(req.getReason()).isEqualTo("Seat confirmation failed");
        assertThat(req.getIdempotencyKey()).isEqualTo(paymentId + "-refund");
    }

    @Test
    void refundPayment_errorResponse_throws() {
        when(stub.refundPayment(any())).thenReturn(RefundPaymentResponse.newBuilder()
            .setError(Error.newBuilder().setCode("REFUND_FAILED").setMessage("nope")).build());

        assertThatThrownBy(() -> adapter.refundPayment(PaymentId.of(UUID.randomUUID().toString()),
                BookingId.of(UUID.randomUUID()), Money.ofVnd(1), "x"))
            .hasMessageContaining("REFUND_FAILED");
    }
}
