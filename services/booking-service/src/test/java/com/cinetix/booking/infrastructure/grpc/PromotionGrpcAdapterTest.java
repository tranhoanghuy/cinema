package com.cinetix.booking.infrastructure.grpc;

import com.cinetix.booking.domain.model.valueobject.BookingId;
import com.cinetix.booking.domain.model.valueobject.CustomerId;
import com.cinetix.booking.domain.model.valueobject.VoucherCode;
import com.cinetix.booking.domain.port.outbound.PromotionPort.RedeemResult;
import com.cinetix.common.domain.valueobject.Money;
import com.cinetix.grpc.common.v1.Error;
import com.cinetix.grpc.promotion.v1.PromotionServiceGrpc;
import com.cinetix.grpc.promotion.v1.RedeemVoucherRequest;
import com.cinetix.grpc.promotion.v1.RedeemVoucherResponse;
import com.cinetix.grpc.promotion.v1.RedeemVoucherSuccess;
import com.cinetix.grpc.promotion.v1.VoidVoucherRequest;
import com.cinetix.grpc.promotion.v1.VoidVoucherResponse;
import io.grpc.Status;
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

/** B-04: redeem must send the voucher UUID; void must not send the code as voucher_id. */
class PromotionGrpcAdapterTest {

    private PromotionServiceGrpc.PromotionServiceBlockingStub stub;
    private PromotionGrpcAdapter adapter;

    private final VoucherCode code = VoucherCode.of("SUMMER50");
    private final BookingId bookingId = BookingId.of(UUID.randomUUID());
    private final CustomerId customerId = CustomerId.of(UUID.randomUUID());

    @BeforeEach
    void setUp() {
        stub = mock(PromotionServiceGrpc.PromotionServiceBlockingStub.class);
        when(stub.withDeadlineAfter(anyLong(), any(TimeUnit.class))).thenReturn(stub);
        adapter = new PromotionGrpcAdapter();
        ReflectionTestUtils.setField(adapter, "stub", stub);
    }

    @Test
    void redeemVoucher_sendsVoucherIdBookingCustomerDiscountAndIdempotencyKey() {
        String voucherId = UUID.randomUUID().toString();
        when(stub.redeemVoucher(any())).thenReturn(RedeemVoucherResponse.newBuilder()
            .setSuccess(RedeemVoucherSuccess.newBuilder().setRedemptionId("red-1")).build());

        RedeemResult result = adapter.redeemVoucher(code, voucherId, bookingId, customerId, Money.ofVnd(20_000));

        assertThat(result).isEqualTo(new RedeemResult.Redeemed("red-1"));
        var captor = ArgumentCaptor.forClass(RedeemVoucherRequest.class);
        verify(stub).redeemVoucher(captor.capture());
        RedeemVoucherRequest req = captor.getValue();
        assertThat(req.getCode()).isEqualTo("SUMMER50");
        assertThat(req.getVoucherId()).isEqualTo(voucherId);
        assertThat(req.getBookingId()).isEqualTo(bookingId.toString());
        assertThat(req.getCustomerId()).isEqualTo(customerId.toString());
        assertThat(req.getDiscountApplied().getAmountMinorUnits()).isEqualTo(20_000);
        assertThat(req.getIdempotencyKey()).isEqualTo(bookingId + "-redeem");
    }

    @Test
    void redeemVoucher_errorResponse_isRejected() {
        when(stub.redeemVoucher(any())).thenReturn(RedeemVoucherResponse.newBuilder()
            .setError(Error.newBuilder().setCode("VOUCHER_NOT_USABLE").setMessage("used")).build());

        RedeemResult result = adapter.redeemVoucher(code, UUID.randomUUID().toString(), bookingId,
            customerId, Money.ofVnd(1));

        assertThat(result).isEqualTo(new RedeemResult.Rejected("VOUCHER_NOT_USABLE", "used"));
    }

    @Test
    void redeemVoucher_transportFailure_isRejected() {
        when(stub.redeemVoucher(any())).thenThrow(Status.UNAVAILABLE.asRuntimeException());

        RedeemResult result = adapter.redeemVoucher(code, UUID.randomUUID().toString(), bookingId,
            customerId, Money.ofVnd(1));

        assertThat(result).isInstanceOf(RedeemResult.Rejected.class);
    }

    @Test
    void voidVoucher_sendsBookingId_andNoVoucherId() {
        when(stub.voidVoucher(any())).thenReturn(VoidVoucherResponse.newBuilder().setSuccess(true).build());

        adapter.voidVoucher(code, bookingId);

        var captor = ArgumentCaptor.forClass(VoidVoucherRequest.class);
        verify(stub).voidVoucher(captor.capture());
        VoidVoucherRequest req = captor.getValue();
        assertThat(req.getBookingId()).isEqualTo(bookingId.toString());
        assertThat(req.getVoucherId()).isEmpty();
        assertThat(req.getIdempotencyKey()).isEqualTo(bookingId + "-void");
    }

    @Test
    void voidVoucher_unsuccessfulResponse_throws() {
        when(stub.voidVoucher(any())).thenReturn(VoidVoucherResponse.newBuilder()
            .setSuccess(false).setError(Error.newBuilder().setCode("VOID_FAILED").setMessage("x")).build());

        assertThatThrownBy(() -> adapter.voidVoucher(code, bookingId)).hasMessageContaining("VOID_FAILED");
    }
}
