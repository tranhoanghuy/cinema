package com.cinetix.booking.domain.port.outbound;

import com.cinetix.booking.domain.model.valueobject.*;
import com.cinetix.common.domain.valueobject.Money;

import java.util.function.Consumer;

public interface PromotionPort {

    VoucherResult validateVoucher(VoucherCode code, CustomerId customerId,
                                   Money orderAmount, ShowtimeId showtimeId);

    /** Reserves the voucher for this booking (saga step, compensated by {@link #voidVoucher}). */
    RedeemResult redeemVoucher(VoucherCode code, String voucherId, BookingId bookingId,
                               CustomerId customerId, Money discount);

    /** Releases the voucher held by this booking. Throws if the promotion service rejects it. */
    void voidVoucher(VoucherCode code, BookingId bookingId);

    sealed interface RedeemResult permits RedeemResult.Redeemed, RedeemResult.Rejected {
        record Redeemed(String redemptionId) implements RedeemResult {}
        record Rejected(String errorCode, String message) implements RedeemResult {}
    }

    sealed interface VoucherResult permits VoucherResult.Valid, VoucherResult.Invalid {
        record Valid(String voucherId, String promotionName,
                     Money discountAmount, Money finalAmount)
            implements VoucherResult {}
        record Invalid(String errorCode, String message)
            implements VoucherResult {}

        static VoucherResult valid(String voucherId, String promoName,
                                    Money discount, Money finalAmount) {
            return new Valid(voucherId, promoName, discount, finalAmount);
        }
        static VoucherResult invalid(String code, String message) {
            return new Invalid(code, message);
        }

        default void ifSuccessOrElse(Consumer<Valid> onValid, Consumer<Invalid> onInvalid) {
            if (this instanceof Valid v) onValid.accept(v);
            else if (this instanceof Invalid i) onInvalid.accept(i);
        }
    }
}
