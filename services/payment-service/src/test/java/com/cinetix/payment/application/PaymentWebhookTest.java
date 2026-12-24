package com.cinetix.payment.application;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.common.exception.ResourceNotFoundException;
import com.cinetix.outbox.OutboxEventPublisher;
import com.cinetix.payment.application.PspWebhook.Outcome;
import com.cinetix.payment.domain.event.PaymentCompletedEvent;
import com.cinetix.payment.domain.event.PaymentFailedEvent;
import com.cinetix.payment.domain.model.Payment;
import com.cinetix.payment.domain.model.PaymentMethod;
import com.cinetix.payment.domain.model.PaymentStatus;
import com.cinetix.payment.infrastructure.persistence.PaymentJpaRepository;
import com.cinetix.payment.infrastructure.persistence.RefundJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PaymentWebhookTest {

    private static final long AMOUNT = 100_000;

    private final PaymentJpaRepository paymentRepo = mock(PaymentJpaRepository.class);
    private final OutboxEventPublisher publisher = mock(OutboxEventPublisher.class);
    private final UUID paymentId = UUID.randomUUID();
    private PaymentApplicationService service;
    private Payment payment;

    @BeforeEach
    void setUp() {
        service = new PaymentApplicationService(paymentRepo, mock(RefundJpaRepository.class), publisher,
            new CheckoutUrl("/mock-psp/booking/{bookingId}"));
        payment = Payment.initiate(UUID.randomUUID(), UUID.randomUUID(), AMOUNT, "VND",
            PaymentMethod.VNPAY, "VNPAY", "/mock-psp", "key", Instant.now().plusSeconds(540));
        when(paymentRepo.findById(paymentId)).thenReturn(Optional.of(payment));
    }

    @Test
    void success_onPending_completesAndPublishes() {
        service.handleWebhook(hook(Outcome.SUCCESS, AMOUNT));

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(payment.getPspTransactionId()).isEqualTo("tx-1");
        verify(publisher).publishAll(argThat(events -> events.size() == 1
            && events.get(0) instanceof PaymentCompletedEvent));
    }

    @Test
    void failed_onPending_failsAndPublishes() {
        service.handleWebhook(hook(Outcome.FAILED, AMOUNT));

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(payment.getFailureReason()).isEqualTo("declined");
        verify(publisher).publishAll(argThat(events -> events.size() == 1
            && events.get(0) instanceof PaymentFailedEvent));
    }

    @Test
    void duplicateSuccess_isNoOp() {
        payment.complete("tx-1");
        service.handleWebhook(hook(Outcome.SUCCESS, AMOUNT));

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        verifyNoInteractions(publisher);
        verify(paymentRepo, never()).save(any());
    }

    @Test
    void duplicateFailure_isNoOp() {
        payment.fail("declined");
        service.handleWebhook(hook(Outcome.FAILED, AMOUNT));

        verifyNoInteractions(publisher);
        verify(paymentRepo, never()).save(any());
    }

    @Test
    void failureAfterSuccess_isConflict() {
        payment.complete("tx-1");
        assertThatThrownBy(() -> service.handleWebhook(hook(Outcome.FAILED, AMOUNT)))
            .isInstanceOf(PaymentStateConflictException.class);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        verifyNoInteractions(publisher);
    }

    @Test
    void successAfterFailure_isConflict() {
        payment.fail("declined");
        assertThatThrownBy(() -> service.handleWebhook(hook(Outcome.SUCCESS, AMOUNT)))
            .isInstanceOf(PaymentStateConflictException.class);
        verifyNoInteractions(publisher);
    }

    @Test
    void successOnCancelled_isConflict() {
        payment.cancel("booking expired");
        assertThatThrownBy(() -> service.handleWebhook(hook(Outcome.SUCCESS, AMOUNT)))
            .isInstanceOf(PaymentStateConflictException.class);
        verifyNoInteractions(publisher);
    }

    @Test
    void amountMismatch_isRejectedWithoutChange() {
        assertThatThrownBy(() -> service.handleWebhook(hook(Outcome.SUCCESS, AMOUNT - 1)))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("errorCode", "AMOUNT_MISMATCH");
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);
        verifyNoInteractions(publisher);
    }

    @Test
    void unknownPayment_isNotFound() {
        PspWebhook unknown = new PspWebhook(UUID.randomUUID(), Outcome.SUCCESS, AMOUNT, "tx-1", null);
        assertThatThrownBy(() -> service.handleWebhook(unknown)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void initiate_pointsPaymentUrlAtCheckoutTemplate() {
        when(paymentRepo.findByIdempotencyKey("new")).thenReturn(Optional.empty());
        UUID bookingId = UUID.randomUUID();

        Payment created = service.initiatePayment(bookingId, UUID.randomUUID(), AMOUNT, "VND",
            "VNPAY", "new", null, "desc", null);

        assertThat(created.getPaymentUrl()).isEqualTo("/mock-psp/booking/" + bookingId);
    }

    @Test
    void initiate_usesTheDeadlineFromBooking() {
        when(paymentRepo.findByIdempotencyKey("new")).thenReturn(Optional.empty());
        Instant deadline = Instant.now().plusSeconds(300);

        Payment created = service.initiatePayment(UUID.randomUUID(), UUID.randomUUID(), AMOUNT, "VND",
            "VNPAY", "new", null, "desc", deadline);

        assertThat(created.getExpiresAt()).isEqualTo(deadline);
    }

    @Test
    void initiate_withoutDeadline_closesWithinTheBookingLifetime() {
        // An older booking-service that does not send expires_at: stay inside its 10 min booking.
        when(paymentRepo.findByIdempotencyKey("new")).thenReturn(Optional.empty());
        Instant before = Instant.now();

        Payment created = service.initiatePayment(UUID.randomUUID(), UUID.randomUUID(), AMOUNT, "VND",
            "VNPAY", "new", null, "desc", null);

        assertThat(created.getExpiresAt()).isBetween(before.plusSeconds(540), Instant.now().plusSeconds(540));
    }

    @Test
    void cancel_publishesOnce_evenWhenRepeated() {
        // B-22: booking closes the session when the customer cancels; a retry must not emit a second event.
        service.cancelPayment(paymentId, "Cancelled by customer");
        service.cancelPayment(paymentId, "Cancelled by customer");

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CANCELLED);
        verify(publisher, times(1)).publishAll(any());
    }

    @Test
    void successWebhook_afterCancel_isAConflict() {
        service.cancelPayment(paymentId, "Cancelled by customer");

        assertThatThrownBy(() -> service.handleWebhook(hook(Outcome.SUCCESS, AMOUNT)))
            .isInstanceOf(PaymentStateConflictException.class);
    }

    private PspWebhook hook(Outcome outcome, long amount) {
        return new PspWebhook(paymentId, outcome, amount, "tx-1", outcome == Outcome.FAILED ? "declined" : null);
    }
}
