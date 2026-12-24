package com.cinetix.booking.application.saga;

import com.cinetix.booking.application.dto.command.CreateBookingCommand;
import com.cinetix.booking.domain.event.BookingConfirmedEvent;
import com.cinetix.booking.domain.event.BookingFailedEvent;
import com.cinetix.booking.domain.model.Booking;
import com.cinetix.booking.domain.model.BookingStatus;
import com.cinetix.booking.domain.model.valueobject.BookingId;
import com.cinetix.booking.domain.model.valueobject.PaymentId;
import com.cinetix.booking.domain.model.valueobject.SeatId;
import com.cinetix.booking.domain.model.valueobject.SeatSelection;
import com.cinetix.booking.domain.model.valueobject.ShowtimeSnapshot;
import com.cinetix.booking.domain.model.valueobject.VoucherCode;
import com.cinetix.booking.domain.port.outbound.BookingRepository;
import com.cinetix.booking.domain.port.outbound.ComboCatalogPort;
import com.cinetix.booking.domain.port.outbound.EventPublisherPort;
import com.cinetix.booking.domain.port.outbound.PaymentPort;
import com.cinetix.booking.domain.port.outbound.PaymentPort.PaymentResult;
import com.cinetix.booking.domain.port.outbound.PromotionPort;
import com.cinetix.booking.domain.port.outbound.PromotionPort.RedeemResult;
import com.cinetix.booking.domain.port.outbound.PromotionPort.VoucherResult;
import com.cinetix.booking.domain.port.outbound.ShowtimePort;
import com.cinetix.booking.domain.port.outbound.ShowtimePort.HoldResult;
import com.cinetix.booking.infrastructure.persistence.SagaStateJpaRepository;
import com.cinetix.common.domain.valueobject.Money;
import com.cinetix.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A5: voucher is reserved (redeemed) right after validation and voided on every failure path. */
class BookingSagaOrchestratorTest {

    private static final String VOUCHER_ID = UUID.randomUUID().toString();
    private static final String PAYMENT_ID = UUID.randomUUID().toString();
    private static final long SEAT_PRICE = 100_000;
    private static final long DISCOUNT = 20_000;
    private static final UUID COMBO_ID = UUID.randomUUID();
    private static final long COMBO_PRICE = 80_000;
    private static final ShowtimeSnapshot SNAPSHOT = new ShowtimeSnapshot(UUID.randomUUID(), "Dune",
        UUID.randomUUID(), "CGV Vincom", "Screen 3", Instant.parse("2026-12-09T13:00:00Z"));

    private BookingRepository bookingRepository;
    private ShowtimePort showtimePort;
    private PaymentPort paymentPort;
    private PromotionPort promotionPort;
    private ComboCatalogPort comboCatalogPort;
    private EventPublisherPort eventPublisher;
    private BookingSagaOrchestrator saga;
    private final AtomicReference<Booking> saved = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        bookingRepository = mock(BookingRepository.class);
        showtimePort = mock(ShowtimePort.class);
        paymentPort = mock(PaymentPort.class);
        promotionPort = mock(PromotionPort.class);
        comboCatalogPort = mock(ComboCatalogPort.class);
        eventPublisher = mock(EventPublisherPort.class);
        when(comboCatalogPort.activeComboPrices()).thenReturn(Map.of(COMBO_ID, Money.ofVnd(COMBO_PRICE)));
        var sagaStateRepository = mock(SagaStateJpaRepository.class);
        when(sagaStateRepository.findById(any())).thenReturn(Optional.empty());
        when(bookingRepository.save(any())).thenAnswer(inv -> {
            saved.set(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(bookingRepository.findById(any())).thenAnswer(inv -> Optional.ofNullable(saved.get()));

        saga = new BookingSagaOrchestrator(bookingRepository, sagaStateRepository, showtimePort,
            paymentPort, promotionPort, comboCatalogPort, eventPublisher,
            Clock.fixed(Instant.parse("2026-12-09T10:00:00Z"), ZoneOffset.UTC));

        when(showtimePort.getShowtime(any())).thenReturn(SNAPSHOT);

        // showtime-service is the price authority: it returns SEAT_PRICE for every requested seat.
        when(showtimePort.holdSeats(any(), any(), any(), anyInt())).thenAnswer(inv -> {
            List<SeatId> seatIds = inv.getArgument(1);
            return HoldResult.success(Instant.parse("2026-12-09T10:10:00Z"), seatIds.stream()
                .map(id -> new ShowtimePort.HeldSeat(id.value().toString(), "B7", "STANDARD",
                    Money.ofVnd(SEAT_PRICE)))
                .toList(), 10);
        });
        when(promotionPort.validateVoucher(any(), any(), any(), any()))
            .thenReturn(VoucherResult.valid(VOUCHER_ID, "Summer", Money.ofVnd(DISCOUNT),
                Money.ofVnd(SEAT_PRICE - DISCOUNT)));
        when(promotionPort.redeemVoucher(any(), any(), any(), any(), any()))
            .thenReturn(new RedeemResult.Redeemed("red-1"));
        when(paymentPort.initiatePayment(any(), any(), any(), any(), any()))
            .thenReturn(PaymentResult.success(PAYMENT_ID, "http://pay", "SIM"));
    }

    private static CreateBookingCommand commandWithVoucher() {
        return command(SEAT_PRICE, "SUMMER50");
    }

    private static CreateBookingCommand command(long clientSeatPrice, String voucherCode) {
        return command(clientSeatPrice, voucherCode, List.of());
    }

    private static CreateBookingCommand command(long clientSeatPrice, String voucherCode,
                                                List<CreateBookingCommand.ComboOrder> combos) {
        return new CreateBookingCommand(UUID.randomUUID(), UUID.randomUUID(),
            List.of(SeatSelection.of(UUID.randomUUID().toString(), "A1", "STANDARD", clientSeatPrice)),
            "VNPAY", voucherCode, combos);
    }

    @Test
    void start_snapshotsShowtimeAndServerSeatCodes() {
        saga.start(command(SEAT_PRICE, null));

        assertThat(saved.get().getShowtime()).isEqualTo(SNAPSHOT);
        assertThat(saved.get().getItems().get(0).getSeatCode()).isEqualTo("B7");
    }

    @Test
    void start_halfACouplePair_isRejected_andSeatReleased() {
        // The client claims STANDARD; showtime-service says it is half of couple pair H1-H2.
        org.mockito.Mockito.doAnswer(inv -> {
            List<SeatId> seatIds = inv.getArgument(1);
            return HoldResult.success(Instant.parse("2026-12-09T10:10:00Z"), seatIds.stream()
                .map(id -> new ShowtimePort.HeldSeat(id.value().toString(), "H1", "COUPLE", Money.ofVnd(SEAT_PRICE)))
                .toList(), 10);
        }).when(showtimePort).holdSeats(any(), any(), any(), anyInt());

        assertThatThrownBy(() -> saga.start(command(SEAT_PRICE, null)))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("errorCode", "COUPLE_SEAT_UNPAIRED");
        verify(showtimePort).releaseSeats(any(), any(), any(), anyString());
        verify(paymentPort, never()).initiatePayment(any(), any(), any(), any(), any());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.FAILED);
    }

    @Test
    void start_unknownShowtime_createsNothing() {
        when(showtimePort.getShowtime(any()))
            .thenThrow(new BusinessException("SHOWTIME_NOT_FOUND", "nope"));

        assertThatThrownBy(() -> saga.start(command(SEAT_PRICE, null)))
            .isInstanceOf(BusinessException.class);
        verify(bookingRepository, never()).save(any());
        verify(showtimePort, never()).holdSeats(any(), any(), any(), anyInt());
    }

    @Test
    void start_alignsSeatHoldAndPaymentDeadlineWithTheBookingExpiry() {
        // B-45: booking 10:00 -> expires 10:10. Payment closes a minute earlier so a last-second payment
        // reaches booking before the expiry job; seats are held two minutes longer so the job can
        // cancel the booking before anyone else can take them.
        saga.start(command(SEAT_PRICE, null));

        assertThat(saved.get().getExpiresAt()).isEqualTo(Instant.parse("2026-12-09T10:10:00Z"));
        verify(showtimePort).holdSeats(any(), any(), any(), eq(12 * 60));
        verify(paymentPort).initiatePayment(any(), any(), any(), anyString(),
            eq(Instant.parse("2026-12-09T10:09:00Z")));
    }

    @Test
    void start_pricesCombosFromCatalog() {
        saga.start(command(SEAT_PRICE, null, List.of(new CreateBookingCommand.ComboOrder(COMBO_ID, 2))));

        assertThat(saved.get().getComboTotal().toLong()).isEqualTo(2 * COMBO_PRICE);
        verify(paymentPort).initiatePayment(any(), any(),
            argThat(m -> m.toLong() == SEAT_PRICE + 2 * COMBO_PRICE), anyString(), any());
    }

    @Test
    void start_unknownOrInactiveCombo_isRejected_beforeHoldingSeats() {
        var unknown = new CreateBookingCommand.ComboOrder(UUID.randomUUID(), 1);

        assertThatThrownBy(() -> saga.start(command(SEAT_PRICE, null, List.of(unknown))))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("COMBO_NOT_AVAILABLE"));

        verify(showtimePort, never()).holdSeats(any(), any(), any(), anyInt());
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void start_withoutCombos_doesNotCallCatalog() {
        saga.start(command(SEAT_PRICE, null));

        verify(comboCatalogPort, never()).activeComboPrices();
    }

    // ── A7: server-side pricing ───────────────────────────────────────────────

    @Test
    void start_ignoresClientSeatPrice_chargesServerPrice() {
        saga.start(command(1, null)); // tampered client: 1 VND per seat

        verify(paymentPort).initiatePayment(any(), any(),
            argThat(m -> m.toLong() == SEAT_PRICE), anyString(), any());
        assertThat(saved.get().getSubtotal().toLong()).isEqualTo(SEAT_PRICE);
        assertThat(saved.get().getItems().get(0).getPrice().toLong()).isEqualTo(SEAT_PRICE);
    }

    @Test
    void start_validatesVoucherAgainstServerPrice() {
        saga.start(command(1, "SUMMER50"));

        verify(promotionPort).validateVoucher(any(), any(),
            argThat(m -> m.toLong() == SEAT_PRICE), any());
    }

    @Test
    void start_heldSeatWithoutServerPrice_releasesSeats_andFails() {
        doReturn(HoldResult.success(Instant.parse("2026-12-09T10:10:00Z"), List.of(), 10))
            .when(showtimePort).holdSeats(any(), any(), any(), anyInt());

        assertThatThrownBy(() -> saga.start(command(SEAT_PRICE, null)))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("SEAT_PRICE_UNAVAILABLE"));

        verify(showtimePort).releaseSeats(any(), any(), any(), anyString());
        verify(paymentPort, never()).initiatePayment(any(), any(), any(), any(), any());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.FAILED);
    }

    @Test
    void start_withVoucher_redeemsValidatedVoucher_beforeInitiatingPayment() {
        BookingId bookingId = saga.start(commandWithVoucher());

        InOrder order = inOrder(promotionPort, paymentPort);
        order.verify(promotionPort).validateVoucher(any(), any(), any(), any());
        order.verify(promotionPort).redeemVoucher(eq(VoucherCode.of("SUMMER50")), eq(VOUCHER_ID),
            eq(bookingId), any(), argThat(m -> m.toLong() == DISCOUNT));
        order.verify(paymentPort).initiatePayment(any(), any(), any(), any(), any());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.PAYMENT_PENDING);
    }

    @Test
    void start_redeemRejected_compensatesAndFails_withoutInitiatingPayment() {
        when(promotionPort.redeemVoucher(any(), any(), any(), any(), any()))
            .thenReturn(new RedeemResult.Rejected("VOUCHER_NOT_USABLE", "already used"));

        assertThatThrownBy(() -> saga.start(commandWithVoucher()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("already used");

        verify(showtimePort).releaseSeats(any(), any(), any(), anyString());
        // Redeem may have succeeded server-side despite a client error (e.g. timeout): void defensively.
        verify(promotionPort).voidVoucher(eq(VoucherCode.of("SUMMER50")), any());
        verify(paymentPort, never()).initiatePayment(any(), any(), any(), any(), any());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.FAILED);
    }

    // ── start(): failure branches ─────────────────────────────────────────────

    @Test
    void start_seatsUnavailable_failsBooking_withoutReleasingOrCharging() {
        doReturn(HoldResult.failure("SEAT_TAKEN", List.of("A1")))
            .when(showtimePort).holdSeats(any(), any(), any(), anyInt());

        assertThatThrownBy(() -> saga.start(commandWithVoucher()))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("SEATS_UNAVAILABLE"));

        // Nothing was held, so there is nothing to release.
        verify(showtimePort, never()).releaseSeats(any(), any(), any(), anyString());
        verify(promotionPort, never()).validateVoucher(any(), any(), any(), any());
        verify(paymentPort, never()).initiatePayment(any(), any(), any(), any(), any());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.FAILED);
        verify(eventPublisher).publishAll(argThat(events ->
            events.stream().anyMatch(BookingFailedEvent.class::isInstance)));
    }

    @Test
    void start_invalidVoucher_releasesSeats_andFails_withoutRedeeming() {
        when(promotionPort.validateVoucher(any(), any(), any(), any()))
            .thenReturn(VoucherResult.invalid("VOUCHER_EXPIRED", "expired"));

        assertThatThrownBy(() -> saga.start(commandWithVoucher()))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("VOUCHER_EXPIRED"));

        verify(showtimePort).releaseSeats(any(), any(), any(), anyString());
        verify(promotionPort, never()).redeemVoucher(any(), any(), any(), any(), any());
        verify(promotionPort, never()).voidVoucher(any(), any());
        verify(paymentPort, never()).initiatePayment(any(), any(), any(), any(), any());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.FAILED);
    }

    @Test
    void start_paymentInitiationFails_voidsVoucher_releasesSeats_andFails() {
        when(paymentPort.initiatePayment(any(), any(), any(), any(), any()))
            .thenReturn(PaymentResult.failure("PSP_UNAVAILABLE", "psp down"));

        assertThatThrownBy(() -> saga.start(commandWithVoucher()))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("PSP_UNAVAILABLE"));

        verify(promotionPort).voidVoucher(eq(VoucherCode.of("SUMMER50")), any());
        verify(showtimePort).releaseSeats(any(), any(), any(), anyString());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.FAILED);
        assertThat(saved.get().getPaymentId()).isNull();
    }

    @Test
    void start_compensationErrorsAreSwallowed_soBookingStillFails() {
        when(paymentPort.initiatePayment(any(), any(), any(), any(), any()))
            .thenReturn(PaymentResult.failure("PSP_UNAVAILABLE", "psp down"));
        doThrow(new IllegalStateException("promotion down")).when(promotionPort).voidVoucher(any(), any());
        doThrow(new IllegalStateException("showtime down"))
            .when(showtimePort).releaseSeats(any(), any(), any(), anyString());

        assertThatThrownBy(() -> saga.start(commandWithVoucher()))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo("PSP_UNAVAILABLE"));

        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.FAILED);
    }

    // ── async payment outcome ─────────────────────────────────────────────────

    @Test
    void onPaymentConfirmed_confirmsSeats_andCompletesBooking() {
        BookingId bookingId = saga.start(commandWithVoucher());

        saga.onPaymentConfirmed(bookingId.value());

        verify(showtimePort).confirmSeats(any(), any(), eq(bookingId));
        verify(paymentPort, never()).refundPayment(any(), any(), any(), anyString());
        verify(promotionPort, never()).voidVoucher(any(), any());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verify(eventPublisher).publishAll(argThat(events ->
            events.stream().anyMatch(BookingConfirmedEvent.class::isInstance)));
    }

    @Test
    void onPaymentFailed_releasesSeats_voidsVoucher_andCancels() {
        BookingId bookingId = saga.start(commandWithVoucher());

        saga.onPaymentFailed(bookingId.value(), "card declined");

        verify(showtimePort).releaseSeats(any(), any(), eq(bookingId), eq("card declined"));
        verify(promotionPort).voidVoucher(eq(VoucherCode.of("SUMMER50")), eq(bookingId));
        verify(paymentPort, never()).refundPayment(any(), any(), any(), anyString());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void onCustomerCancel_closesThePaymentSession_thenCompensates() {
        // B-22: the payment stayed PENDING, so the customer could still pay for a cancelled booking.
        BookingId bookingId = saga.start(commandWithVoucher());

        saga.onCustomerCancel(bookingId.value());

        verify(paymentPort).cancelPayment(eq(PaymentId.of(PAYMENT_ID)), eq(bookingId), anyString());
        verify(showtimePort).releaseSeats(any(), any(), eq(bookingId), anyString());
        verify(promotionPort).voidVoucher(eq(VoucherCode.of("SUMMER50")), eq(bookingId));
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void onCustomerCancel_stillCancels_whenThePaymentCannotBeClosed() {
        // If the payment completed meanwhile, or payment-service is down, the late-payment refund covers it.
        BookingId bookingId = saga.start(command(SEAT_PRICE, null));
        doThrow(new IllegalStateException("PAYMENT_ALREADY_COMPLETED"))
            .when(paymentPort).cancelPayment(any(), any(), anyString());

        saga.onCustomerCancel(bookingId.value());

        verify(showtimePort).releaseSeats(any(), any(), eq(bookingId), anyString());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void onPaymentTimeout_closesThePaymentSession() {
        BookingId bookingId = saga.start(command(SEAT_PRICE, null));

        saga.onPaymentTimeout(bookingId.value());

        verify(paymentPort).cancelPayment(eq(PaymentId.of(PAYMENT_ID)), eq(bookingId), anyString());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void onPaymentFailed_fromPaymentService_doesNotCancelThePaymentAgain() {
        BookingId bookingId = saga.start(command(SEAT_PRICE, null));

        saga.onPaymentFailed(bookingId.value(), "card declined");

        verify(paymentPort, never()).cancelPayment(any(), any(), anyString());
    }

    @Test
    void onPaymentFailed_withoutVoucher_doesNotVoid() {
        BookingId bookingId = saga.start(command(SEAT_PRICE, null));

        saga.onPaymentFailed(bookingId.value(), "card declined");

        verify(promotionPort, never()).voidVoucher(any(), any());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void onPaymentFailed_afterConfirmed_isIgnored() {
        BookingId bookingId = saga.start(commandWithVoucher());
        saga.onPaymentConfirmed(bookingId.value());

        saga.onPaymentFailed(bookingId.value(), "stale failure event");

        verify(showtimePort, never()).releaseSeats(any(), any(), any(), anyString());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void onPaymentConfirmed_afterBookingCancelled_refundsLatePayment_andStaysCancelled() {
        BookingId bookingId = saga.start(commandWithVoucher());
        saga.onPaymentTimeout(bookingId.value()); // expiry job cancels first

        saga.onPaymentConfirmed(bookingId.value()); // ...then the payment completes

        verify(paymentPort).refundPayment(eq(PaymentId.of(PAYMENT_ID)), eq(bookingId),
            argThat(m -> m.toLong() == SEAT_PRICE - DISCOUNT), anyString());
        verify(showtimePort, never()).confirmSeats(any(), any(), any());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void onPaymentConfirmed_lateRefundFails_propagates_soMessageIsDeadLettered() {
        BookingId bookingId = saga.start(commandWithVoucher());
        saga.onPaymentTimeout(bookingId.value());
        doThrow(new IllegalStateException("REFUND_FAILED"))
            .when(paymentPort).refundPayment(any(), any(), any(), anyString());

        assertThatThrownBy(() -> saga.onPaymentConfirmed(bookingId.value()))
            .hasMessageContaining("REFUND_FAILED");
    }

    @Test
    void onPaymentConfirmed_whenAlreadyConfirmed_isNoOp() {
        BookingId bookingId = saga.start(commandWithVoucher());
        saga.onPaymentConfirmed(bookingId.value());

        saga.onPaymentConfirmed(bookingId.value()); // second completed event (different messageId)

        verify(showtimePort).confirmSeats(any(), any(), any()); // only once
        verify(paymentPort, never()).refundPayment(any(), any(), any(), anyString());
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void onPaymentConfirmed_seatConfirmFails_refundsChargedAmount_andVoidsVoucher() {
        BookingId bookingId = saga.start(commandWithVoucher());
        doThrow(new IllegalStateException("showtime down"))
            .when(showtimePort).confirmSeats(any(), any(), any());

        saga.onPaymentConfirmed(bookingId.value());

        verify(paymentPort).refundPayment(eq(PaymentId.of(PAYMENT_ID)), eq(bookingId),
            argThat(m -> m.toLong() == SEAT_PRICE - DISCOUNT), anyString());
        verify(promotionPort).voidVoucher(eq(VoucherCode.of("SUMMER50")), eq(bookingId));
        assertThat(saved.get().getStatus()).isEqualTo(BookingStatus.FAILED);
    }
}
