package com.cinetix.booking.domain.model;

import com.cinetix.booking.domain.event.BookingCancelledEvent;
import com.cinetix.booking.domain.event.BookingConfirmedEvent;
import com.cinetix.booking.domain.event.BookingFailedEvent;
import com.cinetix.booking.domain.event.BookingInitiatedEvent;
import com.cinetix.booking.domain.model.valueobject.CustomerId;
import com.cinetix.booking.domain.model.valueobject.PaymentId;
import com.cinetix.booking.domain.model.valueobject.SeatId;
import com.cinetix.booking.domain.model.valueobject.SeatLabel;
import com.cinetix.booking.domain.model.valueobject.SeatSelection;
import com.cinetix.booking.domain.model.valueobject.ShowtimeId;
import com.cinetix.booking.domain.model.valueobject.ShowtimeSnapshot;
import com.cinetix.booking.domain.model.valueobject.VoucherCode;
import com.cinetix.common.domain.DomainEvent;
import com.cinetix.common.domain.valueobject.Money;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BookingTest {

    private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final long CLIENT_PRICE = 90_000;
    private static final long SERVER_PRICE = 100_000;
    private static final String SEAT_ID = UUID.randomUUID().toString();
    private static final ShowtimeSnapshot SNAPSHOT = new ShowtimeSnapshot(UUID.randomUUID(), "Dune",
        UUID.randomUUID(), "CGV Vincom", "Screen 3", Instant.parse("2026-12-20T12:30:00Z"));

    // ── Factory ──────────────────────────────────────────────────────────────

    @Nested
    class Initiate {

        @Test
        void startsInitiated_withTotalsAndTenMinuteExpiry() {
            Booking booking = initiate(List.of(seat(SEAT_ID)), 50_000);

            assertThat(booking.getStatus()).isEqualTo(BookingStatus.INITIATED);
            assertThat(booking.getSubtotal().toLong()).isEqualTo(CLIENT_PRICE);
            assertThat(booking.getFinalAmount().toLong()).isEqualTo(CLIENT_PRICE + 50_000);
            assertThat(booking.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
            assertThat(booking.pullDomainEvents()).singleElement().isInstanceOf(BookingInitiatedEvent.class);
        }

        @Test
        void rejectsEmptySelection() {
            assertThatThrownBy(() -> initiate(List.of(), 0))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void rejectsMoreThanEightSeats() {
            List<SeatSelection> nine = IntStream.range(0, 9)
                .mapToObj(i -> seat(UUID.randomUUID().toString())).toList();

            assertThatThrownBy(() -> initiate(nine, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Max 8");
        }

        @Test
        void rejectsNegativeComboTotal() {
            assertThatThrownBy(() -> initiate(List.of(seat(SEAT_ID)), -1))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    // ── Happy path ───────────────────────────────────────────────────────────

    @Test
    void deadlines_paymentClosesBeforeTheBooking_andSeatsOutliveIt() {
        // B-45: payment had 15 min against a 10 min booking, so a payment at minute 12 was refunded.
        Booking booking = initiate(List.of(seat(SEAT_ID)), 0);

        assertThat(booking.getExpiresAt()).isEqualTo(NOW.plusSeconds(600));
        assertThat(booking.paymentDeadline()).isEqualTo(NOW.plusSeconds(540));
        assertThat(booking.seatHoldTtlSeconds(CLOCK)).isEqualTo(720);
    }

    @Test
    void seatHoldTtl_countsFromNow_notFromCreation() {
        Booking booking = initiate(List.of(seat(SEAT_ID)), 0);

        assertThat(booking.seatHoldTtlSeconds(Clock.fixed(NOW.plusSeconds(30), ZoneOffset.UTC))).isEqualTo(690);
    }

    @Test
    void happyPath_reachesConfirmed_andEmitsConfirmedEvent() {
        Booking booking = paymentPending(true);

        booking.startConfirming(NOW);
        booking.confirm(NOW);

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(booking.getStatus().isTerminal()).isTrue();
        List<DomainEvent> events = booking.pullDomainEvents();
        assertThat(events.get(events.size() - 1)).isInstanceOf(BookingConfirmedEvent.class);
    }

    @Test
    void confirmedEvent_carriesShowtimeSnapshotAndSeats() {
        Booking booking = paymentPending(false);
        booking.startConfirming(NOW);
        booking.confirm(NOW);

        BookingConfirmedEvent e = (BookingConfirmedEvent) booking.pullDomainEvents().stream()
            .filter(BookingConfirmedEvent.class::isInstance).findFirst().orElseThrow();
        assertThat(e.movieTitle()).isEqualTo("Dune");
        assertThat(e.cinemaName()).isEqualTo("CGV Vincom");
        assertThat(e.screenName()).isEqualTo("Screen 3");
        assertThat(e.showtimeStart()).isEqualTo(SNAPSHOT.startTime());
        assertThat(e.seats()).singleElement().satisfies(s -> {
            assertThat(s.seatCode()).isEqualTo("A1");
            assertThat(s.price().toLong()).isEqualTo(SERVER_PRICE);
        });
    }

    @Test
    void markSeatsHeld_takesSeatCodeFromServer() {
        Booking booking = initiate(List.of(SeatSelection.of(SEAT_ID, "Z99", "STANDARD", 1)), 0);
        booking.markSeatsHeld(Map.of(SeatId.of(SEAT_ID), Money.ofVnd(SERVER_PRICE)),
            Map.of(SeatId.of(SEAT_ID), new SeatLabel("C4", "VIP")), NOW);
        assertThat(booking.getItems().get(0).getSeatCode()).isEqualTo("C4");
        assertThat(booking.getItems().get(0).getSeatCategory()).isEqualTo("VIP");
    }

    @Test
    void unpairedCoupleSeats_findsSeatsWithoutTheirPartner() {
        String h1 = UUID.randomUUID().toString(), h2 = UUID.randomUUID().toString(), h3 = UUID.randomUUID().toString();
        Booking booking = initiate(List.of(
            SeatSelection.of(h1, "H1", "COUPLE", 1), SeatSelection.of(h2, "H2", "COUPLE", 1),
            SeatSelection.of(h3, "H3", "COUPLE", 1)), 0);
        assertThat(booking.unpairedCoupleSeats()).containsExactly("H3");
    }

    @Test
    void unpairedCoupleSeats_ignoresOtherCategoriesAndAcceptsFullPairs() {
        String a = UUID.randomUUID().toString(), b = UUID.randomUUID().toString(), c = UUID.randomUUID().toString();
        Booking booking = initiate(List.of(
            SeatSelection.of(a, "H4", "COUPLE", 1), SeatSelection.of(b, "H3", "COUPLE", 1),
            SeatSelection.of(c, "A7", "STANDARD", 1)), 0);
        assertThat(booking.unpairedCoupleSeats()).isEmpty();
    }

    @Test
    void markSeatsHeld_replacesClientPricesWithServerPrices() {
        Booking booking = seatsHeld();

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.SEATS_HELD);
        assertThat(booking.getItems().get(0).getPrice().toLong()).isEqualTo(SERVER_PRICE);
        assertThat(booking.getSubtotal().toLong()).isEqualTo(SERVER_PRICE);
        assertThat(booking.getFinalAmount().toLong()).isEqualTo(SERVER_PRICE);
    }

    @Test
    void markSeatsHeld_withoutPriceForEverySeat_isRejected_andStateUnchanged() {
        Booking booking = initiate(List.of(seat(SEAT_ID)), 0);

        assertThatThrownBy(() -> booking.markSeatsHeld(Map.of(), NOW))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.INITIATED);
    }

    @Test
    void applyVoucher_reducesFinalAmount() {
        Booking booking = seatsHeld();

        booking.applyVoucher(VoucherCode.of("SUMMER"), Money.ofVnd(20_000), NOW);

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.VOUCHER_APPLIED);
        assertThat(booking.getFinalAmount().toLong()).isEqualTo(SERVER_PRICE - 20_000);
        assertThat(booking.hasVoucher()).isTrue();
    }

    @Test
    void applyVoucher_discountAboveTotal_isRejected_andStateUnchanged() {
        Booking booking = seatsHeld();

        assertThatThrownBy(() -> booking.applyVoucher(VoucherCode.of("HUGE"), Money.ofVnd(SERVER_PRICE + 1), NOW))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.SEATS_HELD);
        assertThat(booking.hasVoucher()).isFalse();
        assertThat(booking.getFinalAmount().toLong()).isEqualTo(SERVER_PRICE);
    }

    // ── Invalid transitions ──────────────────────────────────────────────────

    @Test
    void cannotRequestPayment_beforeSeatsAreHeld() {
        Booking booking = initiate(List.of(seat(SEAT_ID)), 0);

        assertThatThrownBy(() -> booking.markPaymentPending(PaymentId.of(UUID.randomUUID().toString()), "u", NOW))
            .isInstanceOf(InvalidBookingTransitionException.class);
    }

    @Test
    void cannotConfirm_withoutGoingThroughConfirming() {
        Booking booking = paymentPending(false);

        assertThatThrownBy(() -> booking.confirm(NOW))
            .isInstanceOf(InvalidBookingTransitionException.class);
    }

    @Test
    void cannotApplyVoucher_twice() {
        Booking booking = seatsHeld();
        booking.applyVoucher(VoucherCode.of("A"), Money.ofVnd(1_000), NOW);

        assertThatThrownBy(() -> booking.applyVoucher(VoucherCode.of("B"), Money.ofVnd(1_000), NOW))
            .isInstanceOf(InvalidBookingTransitionException.class);
    }

    // ── Compensation ─────────────────────────────────────────────────────────

    @Test
    void paymentFailure_compensatesThenCancels() {
        Booking booking = paymentPending(false);

        booking.startCompensating("payment failed", NOW);
        booking.cancel("payment failed", NOW);

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(booking.pullDomainEvents()).last().isInstanceOf(BookingCancelledEvent.class);
    }

    @Test
    void seatConfirmFailure_compensatesThenFails() {
        Booking booking = paymentPending(false);
        booking.startConfirming(NOW);

        booking.startCompensating("seat confirm failed", NOW);
        booking.fail("seat confirm failed", NOW);

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.FAILED);
        assertThat(booking.pullDomainEvents()).last().isInstanceOf(BookingFailedEvent.class);
    }

    @Test
    void canFail_whileStillInitiated() {
        Booking booking = initiate(List.of(seat(SEAT_ID)), 0);

        booking.fail("seats unavailable", NOW);

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.FAILED);
    }

    @Test
    void cannotFail_onceAwaitingPayment_withoutCompensating() {
        Booking booking = paymentPending(false);

        assertThatThrownBy(() -> booking.fail("boom", NOW))
            .isInstanceOf(InvalidBookingTransitionException.class);
    }

    // ── Terminal states are final ────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(value = BookingStatus.class, names = {"CONFIRMED", "CANCELLED", "FAILED"})
    void terminalBooking_rejectsFail(BookingStatus terminal) {
        Booking booking = inTerminalState(terminal);

        assertThatThrownBy(() -> booking.fail("late failure", NOW))
            .isInstanceOf(InvalidBookingTransitionException.class);
        assertThat(booking.getStatus()).isEqualTo(terminal);
    }

    @ParameterizedTest
    @EnumSource(value = BookingStatus.class, names = {"CONFIRMED", "CANCELLED", "FAILED"})
    void terminalBooking_rejectsCancelAndCompensation(BookingStatus terminal) {
        Booking booking = inTerminalState(terminal);

        assertRejected(booking, b -> b.cancel("user", NOW));
        assertRejected(booking, b -> b.startCompensating("late", NOW));
        assertRejected(booking, b -> b.startConfirming(NOW));
        assertThat(booking.getStatus()).isEqualTo(terminal);
    }

    @ParameterizedTest
    @EnumSource(value = BookingStatus.class, names = {"CONFIRMED", "CANCELLED", "FAILED"})
    void terminalStatus_hasNoOutgoingTransitions(BookingStatus terminal) {
        for (BookingStatus next : BookingStatus.values())
            assertThat(terminal.canTransitionTo(next)).as("%s -> %s", terminal, next).isFalse();
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private static void assertRejected(Booking booking, Consumer<Booking> action) {
        assertThatThrownBy(() -> action.accept(booking)).isInstanceOf(InvalidBookingTransitionException.class);
    }

    private static Booking inTerminalState(BookingStatus terminal) {
        Booking booking = paymentPending(false);
        switch (terminal) {
            case CONFIRMED -> { booking.startConfirming(NOW); booking.confirm(NOW); }
            case CANCELLED -> { booking.startCompensating("x", NOW); booking.cancel("x", NOW); }
            case FAILED -> { booking.startCompensating("x", NOW); booking.fail("x", NOW); }
            default -> throw new IllegalArgumentException(terminal.name());
        }
        return booking;
    }

    private static Booking paymentPending(boolean withVoucher) {
        Booking booking = seatsHeld();
        if (withVoucher) booking.applyVoucher(VoucherCode.of("SUMMER"), Money.ofVnd(10_000), NOW);
        booking.markPaymentPending(PaymentId.of(UUID.randomUUID().toString()), "http://pay", NOW);
        return booking;
    }

    private static Booking seatsHeld() {
        Booking booking = initiate(List.of(seat(SEAT_ID)), 0);
        booking.markSeatsHeld(Map.of(SeatId.of(SEAT_ID), Money.ofVnd(SERVER_PRICE)), NOW);
        return booking;
    }

    private static Booking initiate(List<SeatSelection> seats, long comboTotal) {
        return Booking.initiate(CustomerId.of(UUID.randomUUID()), ShowtimeId.of(UUID.randomUUID()),
            SNAPSHOT, seats.isEmpty() ? Collections.emptyList() : seats,
            "VNPAY", comboTotal, CLOCK);
    }

    private static SeatSelection seat(String seatId) {
        return SeatSelection.of(seatId, "A1", "STANDARD", CLIENT_PRICE);
    }
}
