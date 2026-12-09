package com.cinetix.promotion.application;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.promotion.domain.model.Voucher;
import com.cinetix.promotion.domain.model.VoucherStatus;
import com.cinetix.promotion.infrastructure.persistence.PromotionJpaRepository;
import com.cinetix.promotion.infrastructure.persistence.VoucherJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** B-23: redeem/void must use guarded (conditional) updates, not read-modify-write. */
class PromotionApplicationServiceTest {

    private VoucherJpaRepository vouchers;
    private PromotionJpaRepository promotions;
    private PromotionApplicationService service;

    private final UUID voucherId = UUID.randomUUID();
    private final UUID promotionId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        vouchers = mock(VoucherJpaRepository.class);
        promotions = mock(PromotionJpaRepository.class);
        service = new PromotionApplicationService(vouchers, promotions);
    }

    private Voucher voucher(VoucherStatus status, UUID heldBy) {
        return Voucher.builder().id(voucherId).code("SUMMER50").promotionId(promotionId)
            .status(status).bookingId(heldBy).redemptionId(heldBy == null ? null : UUID.randomUUID())
            .expiresAt(Instant.now().plus(1, ChronoUnit.DAYS)).build();
    }

    private UUID redeem() {
        return service.redeemVoucher("SUMMER50", voucherId, customerId, bookingId, 20_000, bookingId + "-redeem");
    }

    @Test
    void redeem_winsGuardedUpdate_andCountsOneUse() {
        when(vouchers.findById(voucherId)).thenReturn(Optional.of(voucher(VoucherStatus.ACTIVE, null)));
        when(vouchers.redeemIfActive(eq(voucherId), eq(bookingId), any(), any())).thenReturn(1);
        when(promotions.incrementUsesIfAvailable(promotionId)).thenReturn(1);

        assertThat(redeem()).isNotNull();

        verify(promotions).incrementUsesIfAvailable(promotionId);
    }

    @Test
    void redeem_losesRaceToAnotherBooking_isRejected_andDoesNotCountUse() {
        when(vouchers.findById(voucherId))
            .thenReturn(Optional.of(voucher(VoucherStatus.ACTIVE, null)))               // read before update
            .thenReturn(Optional.of(voucher(VoucherStatus.REDEEMED, UUID.randomUUID()))); // re-read: someone else
        when(vouchers.redeemIfActive(eq(voucherId), eq(bookingId), any(), any())).thenReturn(0);

        assertThatThrownBy(this::redeem)
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("VOUCHER_ALREADY_REDEEMED"));

        verify(promotions, never()).incrementUsesIfAvailable(any());
    }

    @Test
    void redeem_racingRetryOfSameBooking_isIdempotent() {
        Voucher heldBySameBooking = voucher(VoucherStatus.REDEEMED, bookingId);
        when(vouchers.findById(voucherId))
            .thenReturn(Optional.of(voucher(VoucherStatus.ACTIVE, null)))
            .thenReturn(Optional.of(heldBySameBooking));
        when(vouchers.redeemIfActive(eq(voucherId), eq(bookingId), any(), any())).thenReturn(0);

        assertThat(redeem()).isEqualTo(heldBySameBooking.getRedemptionId());

        verify(promotions, never()).incrementUsesIfAvailable(any());
    }

    @Test
    void redeem_whenPromotionExhausted_isRejected() {
        when(vouchers.findById(voucherId)).thenReturn(Optional.of(voucher(VoucherStatus.ACTIVE, null)));
        when(vouchers.redeemIfActive(eq(voucherId), eq(bookingId), any(), any())).thenReturn(1);
        when(promotions.incrementUsesIfAvailable(promotionId)).thenReturn(0);

        // Exception rolls back the voucher update (class-level @Transactional).
        assertThatThrownBy(this::redeem)
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("PROMOTION_EXHAUSTED"));
    }

    @Test
    void void_releasesHeldVoucher_andGivesBackOneUse() {
        when(vouchers.findByBookingId(bookingId)).thenReturn(Optional.of(voucher(VoucherStatus.REDEEMED, bookingId)));
        when(vouchers.releaseIfRedeemedBy(voucherId, bookingId)).thenReturn(1);

        service.voidVoucher(null, bookingId, bookingId + "-void");

        verify(promotions).decrementUses(promotionId);
    }

    @Test
    void void_alreadyReleasedConcurrently_doesNotGiveBackUseTwice() {
        when(vouchers.findByBookingId(bookingId)).thenReturn(Optional.of(voucher(VoucherStatus.REDEEMED, bookingId)));
        when(vouchers.releaseIfRedeemedBy(voucherId, bookingId)).thenReturn(0);

        service.voidVoucher(null, bookingId, bookingId + "-void");

        verify(promotions, never()).decrementUses(any());
    }
}
