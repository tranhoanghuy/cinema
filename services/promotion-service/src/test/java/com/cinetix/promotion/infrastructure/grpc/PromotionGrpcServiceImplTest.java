package com.cinetix.promotion.infrastructure.grpc;

import com.cinetix.grpc.promotion.v1.VoidVoucherRequest;
import com.cinetix.grpc.promotion.v1.VoidVoucherResponse;
import com.cinetix.promotion.application.PromotionApplicationService;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** B-04: voiding is keyed by booking id; voucher_id is optional and must not be required. */
class PromotionGrpcServiceImplTest {

    @Test
    @SuppressWarnings("unchecked")
    void voidVoucher_withoutVoucherId_voidsByBookingId() {
        var appService = mock(PromotionApplicationService.class);
        var service = new PromotionGrpcServiceImpl(appService);
        StreamObserver<VoidVoucherResponse> observer = mock(StreamObserver.class);
        UUID bookingId = UUID.randomUUID();

        service.voidVoucher(VoidVoucherRequest.newBuilder()
            .setBookingId(bookingId.toString())
            .setIdempotencyKey(bookingId + "-void")
            .build(), observer);

        verify(appService).voidVoucher(isNull(), org.mockito.ArgumentMatchers.eq(bookingId),
            org.mockito.ArgumentMatchers.eq(bookingId + "-void"));
        var captor = ArgumentCaptor.forClass(VoidVoucherResponse.class);
        verify(observer).onNext(captor.capture());
        assertThat(captor.getValue().getSuccess()).isTrue();
        verify(observer).onCompleted();
    }
}
