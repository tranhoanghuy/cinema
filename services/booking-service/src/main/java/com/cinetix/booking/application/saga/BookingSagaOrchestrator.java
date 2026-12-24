package com.cinetix.booking.application.saga;

import com.cinetix.booking.application.dto.command.CreateBookingCommand;
import com.cinetix.booking.domain.model.Booking;
import com.cinetix.booking.domain.model.BookingStatus;
import com.cinetix.booking.domain.model.SagaStep;
import com.cinetix.booking.domain.model.valueobject.*;
import com.cinetix.booking.domain.port.outbound.*;
import com.cinetix.booking.infrastructure.persistence.SagaStateEntity;
import com.cinetix.booking.infrastructure.persistence.SagaStateJpaRepository;
import com.cinetix.common.domain.valueobject.Money;
import com.cinetix.common.exception.BusinessException;
import com.cinetix.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional
@Slf4j
@RequiredArgsConstructor
public class BookingSagaOrchestrator {

    private final BookingRepository bookingRepository;
    private final SagaStateJpaRepository sagaStateRepository;
    private final ShowtimePort showtimePort;
    private final PaymentPort paymentPort;
    private final PromotionPort promotionPort;
    private final ComboCatalogPort comboCatalogPort;
    private final EventPublisherPort eventPublisher;
    private final Clock clock;

    /**
     * Starts the booking saga: hold seats → (optionally) validate voucher → initiate payment.
     * noRollbackFor ensures failure branches persist the FAILED booking before throwing.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public BookingId start(CreateBookingCommand cmd) {
        // Step 0: price combos from the catalog before anything is created (A7 / B-06).
        long comboTotal = priceCombos(cmd.combos());

        // Step 0b: snapshot the showtime (movie, cinema, screen, start). It is the source for booking
        // history, tickets and notifications, and the cinema/movie ids no longer come from the client.
        ShowtimeSnapshot showtime = showtimePort.getShowtime(ShowtimeId.of(cmd.showtimeId()));

        // Step 1: Create booking aggregate
        Booking booking = Booking.initiate(
                CustomerId.of(cmd.customerId()),
                ShowtimeId.of(cmd.showtimeId()),
                showtime,
                cmd.selections(),
                cmd.paymentMethod(),
                comboTotal,
                clock
        );

        // Step 2 & 3: Persist and publish initial events
        bookingRepository.save(booking);
        eventPublisher.publishAll(booking.pullDomainEvents());

        // Step 4: Create and persist saga state
        SagaStateEntity saga = SagaStateEntity.create(booking.getId().value());
        sagaStateRepository.save(saga);

        // Step 5: Hold seats
        ShowtimePort.HoldResult holdResult = showtimePort.holdSeats(
                booking.getShowtimeId(),
                booking.getSeatIds(),
                booking.getId(),
                booking.seatHoldTtlSeconds(clock)
        );

        if (holdResult instanceof ShowtimePort.HoldResult.Failure f) {
            booking.fail("Seats unavailable: " + f.errorCode(), clock.instant());
            bookingRepository.save(booking);
            eventPublisher.publishAll(booking.pullDomainEvents());
            updateSaga(booking.getId(), SagaStep.COMPENSATED, f.errorCode());
            throw new BusinessException("SEATS_UNAVAILABLE",
                    "Seats not available: " + String.join(",", f.unavailableSeats()));
        }

        // HoldResult.Success path. showtime-service is the price authority: client-sent seat
        // prices are only a display hint and are replaced here (A7 / B-06).
        Map<SeatId, Money> serverPrices = ((ShowtimePort.HoldResult.Success) holdResult).heldSeats().stream()
                .filter(s -> s.price() != null)
                .collect(Collectors.toMap(s -> SeatId.of(s.seatId()),
                        ShowtimePort.HeldSeat::price, (a, b) -> a));
        if (!serverPrices.keySet().containsAll(booking.getSeatIds())) {
            tryReleaseSeats(booking, "Seat price unavailable");
            booking.fail("Seat price unavailable", clock.instant());
            bookingRepository.save(booking);
            eventPublisher.publishAll(booking.pullDomainEvents());
            updateSaga(booking.getId(), SagaStep.COMPENSATED, "SEAT_PRICE_UNAVAILABLE");
            throw new BusinessException("SEAT_PRICE_UNAVAILABLE", "Could not price the held seats");
        }
        Map<SeatId, SeatLabel> serverLabels = ((ShowtimePort.HoldResult.Success) holdResult).heldSeats().stream()
                .collect(Collectors.toMap(s -> SeatId.of(s.seatId()),
                        s -> new SeatLabel(s.seatCode(), s.category()), (a, b) -> a));
        booking.markSeatsHeld(serverPrices, serverLabels, clock.instant());
        updateSaga(booking.getId(), SagaStep.HOLD_SEATS, null);

        // Couple seats are sold in pairs; checked on server data, after the hold (F-19).
        List<String> unpaired = booking.unpairedCoupleSeats();
        if (!unpaired.isEmpty()) {
            tryReleaseSeats(booking, "Couple seat without its pair");
            booking.fail("Couple seat without its pair: " + String.join(",", unpaired), clock.instant());
            bookingRepository.save(booking);
            eventPublisher.publishAll(booking.pullDomainEvents());
            updateSaga(booking.getId(), SagaStep.COMPENSATED, "COUPLE_SEAT_UNPAIRED");
            throw new BusinessException("COUPLE_SEAT_UNPAIRED",
                    "Couple seats must be booked in pairs: " + String.join(",", unpaired));
        }

        // Step 6: Validate voucher (optional)
        if (cmd.voucherCode() != null && !cmd.voucherCode().isBlank()) {
            PromotionPort.VoucherResult voucherResult = promotionPort.validateVoucher(
                    VoucherCode.of(cmd.voucherCode()),
                    booking.getCustomerId(),
                    booking.getFinalAmount(),
                    booking.getShowtimeId()
            );

            if (voucherResult instanceof PromotionPort.VoucherResult.Invalid inv) {
                tryReleaseSeats(booking, "Invalid voucher: " + inv.errorCode());
                booking.fail("Invalid voucher: " + inv.errorCode(), clock.instant());
                bookingRepository.save(booking);
                eventPublisher.publishAll(booking.pullDomainEvents());
                updateSaga(booking.getId(), SagaStep.COMPENSATED, inv.errorCode());
                throw new BusinessException(inv.errorCode(), inv.message());
            }

            // VoucherResult.Valid path
            PromotionPort.VoucherResult.Valid v = (PromotionPort.VoucherResult.Valid) voucherResult;
            booking.applyVoucher(VoucherCode.of(cmd.voucherCode()), v.discountAmount(), clock.instant());

            // Step 6b: Reserve the voucher now (reversible step, compensated by voidVoucher), so a
            // single-use voucher cannot be spent by two concurrent bookings.
            PromotionPort.RedeemResult redeemResult = promotionPort.redeemVoucher(
                    booking.getAppliedVoucher(), v.voucherId(), booking.getId(),
                    booking.getCustomerId(), v.discountAmount());

            if (redeemResult instanceof PromotionPort.RedeemResult.Rejected rej) {
                tryVoidVoucher(booking); // outcome may be unknown (timeout): release defensively
                tryReleaseSeats(booking, "Voucher redemption failed: " + rej.errorCode());
                booking.fail("Voucher redemption failed: " + rej.errorCode(), clock.instant());
                bookingRepository.save(booking);
                eventPublisher.publishAll(booking.pullDomainEvents());
                updateSaga(booking.getId(), SagaStep.COMPENSATED, rej.errorCode());
                throw new BusinessException(rej.errorCode(), rej.message());
            }
            updateSaga(booking.getId(), SagaStep.VALIDATE_VOUCHER, null);
        }

        // Step 7: Initiate payment
        PaymentPort.PaymentResult paymentResult = paymentPort.initiatePayment(
                booking.getId(),
                booking.getCustomerId(),
                booking.getFinalAmount(),
                booking.getPaymentMethod(),
                booking.paymentDeadline()
        );

        if (paymentResult instanceof PaymentPort.PaymentResult.Failure f) {
            tryVoidVoucher(booking);
            tryReleaseSeats(booking, "Payment initiation failed: " + f.errorCode());
            booking.fail("Payment initiation failed: " + f.errorCode(), clock.instant());
            bookingRepository.save(booking);
            eventPublisher.publishAll(booking.pullDomainEvents());
            updateSaga(booking.getId(), SagaStep.COMPENSATED, f.errorCode());
            throw new BusinessException(f.errorCode(), f.message());
        }

        // PaymentResult.Success path
        PaymentPort.PaymentResult.Success s = (PaymentPort.PaymentResult.Success) paymentResult;
        booking.markPaymentPending(PaymentId.of(s.paymentId()), s.paymentUrl(), clock.instant());
        updateSaga(booking.getId(), SagaStep.AWAIT_PAYMENT, null);

        bookingRepository.save(booking);
        eventPublisher.publishAll(booking.pullDomainEvents());

        return booking.getId();
    }

    /**
     * Called when an asynchronous payment confirmation is received.
     */
    @Transactional
    public void onPaymentConfirmed(UUID bookingId) {
        Booking booking = bookingRepository.findById(BookingId.of(bookingId))
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

        BookingStatus status = booking.getStatus();
        if (status == BookingStatus.CONFIRMED || status == BookingStatus.CONFIRMING) {
            log.info("Booking {} already {}, ignoring duplicate payment confirmation", bookingId, status);
            return;
        }
        if (status == BookingStatus.CANCELLED || status == BookingStatus.FAILED) {
            // Late payment: the booking was already compensated (seats/voucher released), but the
            // customer has now been charged. Refund it; let a failure propagate so the message is
            // dead-lettered and retried instead of the money being silently kept.
            log.warn("Payment completed for booking {} in status {}: refunding late payment", bookingId, status);
            paymentPort.refundPayment(booking.getPaymentId(), booking.getId(),
                    booking.getFinalAmount(), "Late payment for " + status + " booking");
            updateSaga(booking.getId(), SagaStep.COMPENSATED, "Late payment refunded");
            return;
        }

        booking.startConfirming(clock.instant());
        bookingRepository.save(booking);

        try {
            showtimePort.confirmSeats(booking.getShowtimeId(), booking.getSeatIds(), booking.getId());
        } catch (Exception e) {
            log.error("Failed to confirm seats for booking {}: {}", bookingId, e.getMessage(), e);
            booking.startCompensating("Seat confirmation failed", clock.instant());
            tryRefundPayment(booking);
            if (booking.hasVoucher()) {
                tryVoidVoucher(booking);
            }
            booking.fail("Confirm seats failed", clock.instant());
            bookingRepository.save(booking);
            eventPublisher.publishAll(booking.pullDomainEvents());
            updateSaga(booking.getId(), SagaStep.COMPENSATED, "Seat confirmation failed");
            return;
        }

        booking.confirm(clock.instant());
        bookingRepository.save(booking);
        eventPublisher.publishAll(booking.pullDomainEvents());

        updateSaga(booking.getId(), SagaStep.COMPLETED, null);
    }

    /**
     * Called when an asynchronous payment failure is received.
     */
    @Transactional
    public void onPaymentFailed(UUID bookingId, String reason) {
        Booking booking = bookingRepository.findById(BookingId.of(bookingId))
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

        BookingStatus status = booking.getStatus();
        if (status == BookingStatus.CONFIRMED
                || status == BookingStatus.CANCELLED
                || status == BookingStatus.FAILED) {
            log.warn("Booking {} is already in terminal status {}, ignoring payment failure", bookingId, status);
            return;
        }

        booking.startCompensating(reason, clock.instant());

        if (booking.hasVoucher()) {
            tryVoidVoucher(booking);
        }

        tryReleaseSeats(booking, reason);

        booking.cancel(reason, clock.instant());
        bookingRepository.save(booking);
        eventPublisher.publishAll(booking.pullDomainEvents());

        updateSaga(booking.getId(), SagaStep.COMPENSATED, reason);
    }

    /**
     * Called when the payment window has timed out.
     */
    @Transactional
    public void onPaymentTimeout(UUID bookingId) {
        closePaymentThenCompensate(bookingId, "Payment timed out");
    }

    /** The customer cancelled while the payment session was open (B-22). */
    @Transactional
    public void onCustomerCancel(UUID bookingId) {
        closePaymentThenCompensate(bookingId, "Cancelled by customer");
    }

    /**
     * Closes the payment session first, so the customer can no longer pay for a booking that is being
     * cancelled. Best effort: if the payment already completed or payment-service is down, the booking
     * is still cancelled and a later payment.completed is refunded by {@link #onPaymentConfirmed}.
     */
    private void closePaymentThenCompensate(UUID bookingId, String reason) {
        Booking booking = bookingRepository.findById(BookingId.of(bookingId))
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));
        if (booking.getStatus() == BookingStatus.PAYMENT_PENDING && booking.getPaymentId() != null) {
            try {
                paymentPort.cancelPayment(booking.getPaymentId(), booking.getId(), reason);
            } catch (Exception e) {
                log.warn("Could not close payment {} of booking {} ({}); a late payment will be refunded: {}",
                        booking.getPaymentId(), bookingId, reason, e.getMessage());
            }
        }
        onPaymentFailed(bookingId, reason);
    }

    // ── Private helpers ──────────────────────────────────────────────────────

    private long priceCombos(List<CreateBookingCommand.ComboOrder> combos) {
        if (combos == null || combos.isEmpty()) return 0L;
        Map<UUID, Money> prices = comboCatalogPort.activeComboPrices();
        long total = 0L;
        for (CreateBookingCommand.ComboOrder order : combos) {
            Money price = prices.get(order.comboId());
            if (price == null)
                throw new BusinessException("COMBO_NOT_AVAILABLE", "Combo not available: " + order.comboId());
            total = Math.addExact(total, Math.multiplyExact(price.toLong(), (long) order.quantity()));
        }
        return total;
    }

    private void tryReleaseSeats(Booking booking, String reason) {
        try {
            showtimePort.releaseSeats(booking.getShowtimeId(), booking.getSeatIds(), booking.getId(), reason);
        } catch (Exception e) {
            log.warn("Failed to release seats for booking {}: {}", booking.getId(), e.getMessage(), e);
        }
    }

    private void tryVoidVoucher(Booking booking) {
        try {
            promotionPort.voidVoucher(booking.getAppliedVoucher(), booking.getId());
        } catch (Exception e) {
            log.warn("Failed to void voucher for booking {}: {}", booking.getId(), e.getMessage(), e);
        }
    }

    private void tryRefundPayment(Booking booking) {
        try {
            paymentPort.refundPayment(booking.getPaymentId(), booking.getId(),
                    booking.getFinalAmount(), "Booking compensation");
        } catch (Exception e) {
            // Customer was charged but not refunded: needs retry / manual reconciliation (see roadmap D3).
            log.error("Failed to refund payment for booking {}: {}", booking.getId(), e.getMessage(), e);
        }
    }

    private void updateSaga(BookingId id, SagaStep step, String reason) {
        sagaStateRepository.findById(id.value()).ifPresent(saga -> {
            saga.advance(step, reason);
            sagaStateRepository.save(saga);
        });
    }
}
