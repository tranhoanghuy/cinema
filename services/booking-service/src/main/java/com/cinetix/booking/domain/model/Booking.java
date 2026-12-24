package com.cinetix.booking.domain.model;

import com.cinetix.booking.domain.event.*;
import com.cinetix.booking.domain.model.valueobject.*;
import com.cinetix.common.domain.AggregateRoot;
import com.cinetix.common.domain.valueobject.Money;
import jakarta.persistence.*;
import lombok.*;

import java.time.*;
import java.util.*;

@Entity
@Table(name = "bookings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Booking extends AggregateRoot<BookingId> {

    @EmbeddedId
    @AttributeOverride(name = "value", column = @Column(name = "id"))
    private BookingId id;

    @Embedded
    @AttributeOverride(name = "value", column = @Column(name = "customer_id", nullable = false))
    private CustomerId customerId;

    @Embedded
    @AttributeOverride(name = "value", column = @Column(name = "showtime_id", nullable = false))
    private ShowtimeId showtimeId;

    @Embedded
    private ShowtimeSnapshot showtime;

    @OneToMany(mappedBy = "booking", cascade = CascadeType.ALL,
               orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("seatCode ASC")
    private List<BookingItem> items = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private BookingStatus status;

    @Column(name = "subtotal", nullable = false)
    private long subtotalValue;

    @Column(name = "combo_total", nullable = false)
    private long comboTotalValue = 0L;

    @Column(name = "discount_amount", nullable = false)
    private long discountAmountValue = 0L;

    @Column(name = "final_amount", nullable = false)
    private long finalAmountValue;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "VND";

    @Embedded
    @AttributeOverride(name = "value", column = @Column(name = "voucher_code"))
    private VoucherCode appliedVoucher;

    @Embedded
    @AttributeOverride(name = "value", column = @Column(name = "payment_id"))
    private PaymentId paymentId;

    @Column(name = "payment_method", length = 30)
    private String paymentMethod;

    @Column(name = "payment_url")
    private String paymentUrl;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    private static final int MAX_SEATS = 8;
    private static final Duration TTL   = Duration.ofMinutes(10);
    /** The PSP session closes this long before the booking, so a last-second payment reaches us in time. */
    private static final Duration PAYMENT_GRACE = Duration.ofMinutes(1);
    /** Seats stay held this long after the booking expires: the expiry job runs every minute (B-45). */
    private static final Duration SEAT_HOLD_MARGIN = Duration.ofMinutes(2);

    // ── Factory ──────────────────────────────────────────────────────────────
    public static Booking initiate(CustomerId customerId, ShowtimeId showtimeId,
                                    ShowtimeSnapshot showtime,
                                    List<SeatSelection> selections, String paymentMethod,
                                    long comboTotal, Clock clock) {
        Objects.requireNonNull(customerId);
        Objects.requireNonNull(showtimeId);
        Objects.requireNonNull(showtime);
        if (selections == null || selections.isEmpty())
            throw new IllegalArgumentException("At least one seat required");
        if (selections.size() > MAX_SEATS)
            throw new IllegalArgumentException("Max " + MAX_SEATS + " seats per booking");
        if (comboTotal < 0)
            throw new IllegalArgumentException("Combo total cannot be negative");

        var b = new Booking();
        b.id            = BookingId.generate();
        b.customerId    = customerId;
        b.showtimeId    = showtimeId;
        b.showtime      = showtime;
        b.status        = BookingStatus.INITIATED;
        b.paymentMethod = paymentMethod;
        b.createdAt     = clock.instant();
        b.updatedAt     = clock.instant();
        b.expiresAt     = b.createdAt.plus(TTL);

        selections.forEach(s -> b.items.add(BookingItem.of(b, s.seatId(), s.seatCode(), s.category(), s.price())));
        b.subtotalValue    = b.items.stream().mapToLong(i -> i.getPrice().toLong()).sum();
        b.comboTotalValue  = comboTotal;
        b.finalAmountValue = b.subtotalValue + comboTotal;
        b.registerEvent(new BookingInitiatedEvent(UUID.randomUUID(), b.id, customerId, showtimeId, b.createdAt));
        return b;
    }

    // ── Transitions ───────────────────────────────────────────────────────────
    /** Seats are held; item prices are replaced by the authoritative server-side prices. */
    public void markSeatsHeld(Map<SeatId, Money> serverPrices, Instant at) {
        markSeatsHeld(serverPrices, Map.of(), at);
    }

    /** As above, and seat codes/categories from showtime-service replace the client-sent ones (they end up on tickets). */
    public void markSeatsHeld(Map<SeatId, Money> serverPrices, Map<SeatId, SeatLabel> serverLabels, Instant at) {
        for (BookingItem item : items)
            if (!serverPrices.containsKey(item.getSeatId()))
                throw new IllegalArgumentException("No server price for seat " + item.getSeatId());
        transition(BookingStatus.SEATS_HELD, at);
        items.forEach(item -> {
            item.reprice(serverPrices.get(item.getSeatId()));
            item.relabel(serverLabels.get(item.getSeatId()));
        });
        this.subtotalValue    = items.stream().mapToLong(i -> i.getPrice().toLong()).sum();
        this.finalAmountValue = subtotalValue + comboTotalValue;
    }

    public void applyVoucher(VoucherCode code, Money discount, Instant at) {
        long discounted = subtotalValue + comboTotalValue - discount.toLong();
        if (discounted < 0) throw new IllegalArgumentException("Discount exceeds total");
        transition(BookingStatus.VOUCHER_APPLIED, at);
        this.appliedVoucher      = code;
        this.discountAmountValue = discount.toLong();
        this.finalAmountValue    = discounted;
    }

    public void markPaymentPending(PaymentId paymentId, String paymentUrl, Instant at) {
        if (status != BookingStatus.SEATS_HELD && status != BookingStatus.VOUCHER_APPLIED)
            throw new InvalidBookingTransitionException(id, status, BookingStatus.PAYMENT_PENDING);
        this.status     = BookingStatus.PAYMENT_PENDING;
        this.paymentId  = paymentId;
        this.paymentUrl = paymentUrl;
        this.updatedAt  = at;
    }

    public void startConfirming(Instant at)            { transition(BookingStatus.CONFIRMING, at); }
    public void startCompensating(String reason, Instant at) {
        transition(BookingStatus.COMPENSATING, at);
        registerEvent(new BookingCompensationStartedEvent(UUID.randomUUID(), id, reason, at));
    }

    public void confirm(Instant at) {
        transition(BookingStatus.CONFIRMED, at);
        registerEvent(new BookingConfirmedEvent(UUID.randomUUID(), id, customerId, showtimeId,
            getSeatIds(), getFinalAmount(), appliedVoucher, paymentMethod, at,
            showtime.movieTitle(), showtime.cinemaName(), showtime.screenName(), showtime.startTime(),
            items.stream().map(i -> new BookingConfirmedEvent.ConfirmedSeat(
                i.getSeatId(), i.getSeatCode(), i.getSeatCategory(), i.getPrice())).toList()));
    }

    public void cancel(String reason, Instant at) {
        if (!status.canTransitionTo(BookingStatus.CANCELLED) && status != BookingStatus.COMPENSATING)
            throw new InvalidBookingTransitionException(id, status, BookingStatus.CANCELLED);
        this.status    = BookingStatus.CANCELLED;
        this.updatedAt = at;
        registerEvent(new BookingCancelledEvent(UUID.randomUUID(), id, customerId, reason, at));
    }

    public void fail(String reason, Instant at) {
        transition(BookingStatus.FAILED, at);
        registerEvent(new BookingFailedEvent(UUID.randomUUID(), id, reason, at));
    }

    // ── Queries ───────────────────────────────────────────────────────────────
    /**
     * Couple seats are sold in pairs: columns 1-2, 3-4, ... of a row (F-19). Returns the codes of couple
     * seats in this booking whose partner is not in it. Run after {@link #markSeatsHeld}, so the
     * categories and codes are showtime-service's, not the client's.
     */
    public List<String> unpairedCoupleSeats() {
        Set<String> codes = new HashSet<>();
        items.forEach(i -> codes.add(i.getSeatCode()));
        List<String> unpaired = new ArrayList<>();
        for (BookingItem i : items) {
            if (!"COUPLE".equals(i.getSeatCategory())) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([A-Za-z]+)(\\d+)$").matcher(i.getSeatCode());
            if (!m.matches()) { unpaired.add(i.getSeatCode()); continue; }
            int col = Integer.parseInt(m.group(2));
            String partner = m.group(1) + (col % 2 == 1 ? col + 1 : col - 1);
            if (!codes.contains(partner)) unpaired.add(i.getSeatCode());
        }
        return unpaired;
    }

    /** When the payment session must close: before the booking expires, never after it (B-45). */
    public Instant paymentDeadline() { return expiresAt.minus(PAYMENT_GRACE); }

    /** Seat hold TTL from now, ending after the booking expires so seats are never freed under a live booking. */
    public int seatHoldTtlSeconds(Clock clock) {
        long seconds = Duration.between(clock.instant(), expiresAt.plus(SEAT_HOLD_MARGIN)).toSeconds();
        return (int) Math.max(1, seconds);
    }

    public boolean isExpired(Clock clock) { return Instant.now(clock).isAfter(expiresAt); }
    public boolean hasVoucher()          { return appliedVoucher != null; }
    public boolean isPaid()              { return paymentId != null; }

    public List<SeatId> getSeatIds() {
        return items.stream().map(BookingItem::getSeatId).toList();
    }
    public Money getSubtotal()        { return Money.ofVnd(subtotalValue); }
    public Money getComboTotal()      { return Money.ofVnd(comboTotalValue); }
    public Money getFinalAmount()     { return Money.ofVnd(finalAmountValue); }
    public Money getDiscountAmount()  { return Money.ofVnd(discountAmountValue); }

    @Override public BookingId getId() { return id; }

    private void transition(BookingStatus next, Instant at) {
        if (!status.canTransitionTo(next))
            throw new InvalidBookingTransitionException(id, status, next);
        this.status    = next;
        this.updatedAt = at;
    }
}
