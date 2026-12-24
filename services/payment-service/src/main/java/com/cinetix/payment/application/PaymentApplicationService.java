package com.cinetix.payment.application;

import com.cinetix.payment.domain.event.*;
import com.cinetix.payment.domain.model.*;
import com.cinetix.outbox.OutboxEventPublisher;
import com.cinetix.payment.infrastructure.persistence.PaymentJpaRepository;
import com.cinetix.payment.infrastructure.persistence.RefundJpaRepository;
import com.cinetix.common.exception.BusinessException;
import com.cinetix.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class PaymentApplicationService {

    private final PaymentJpaRepository      paymentRepo;
    private final RefundJpaRepository       refundRepo;
    private final OutboxEventPublisher        publisher;
    private final CheckoutUrl               checkoutUrl;

    /**
     * Used when booking-service sends no deadline (older caller). Stays inside its 10 min booking,
     * one minute short like the deadline booking computes itself (B-45).
     */
    static final Duration DEFAULT_SESSION = Duration.ofMinutes(9);

    /**
     * Initiate a payment. Returns the new Payment or the existing one if idempotency key matches.
     * {@code expiresAt} is when the checkout session closes, derived by booking from its own expiry.
     */
    public Payment initiatePayment(UUID bookingId, UUID customerId, long amount, String currency,
                                    String methodStr, String idempotencyKey,
                                    String returnUrl, String description, Instant expiresAt) {
        // Idempotency check
        var existing = paymentRepo.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            log.info("Idempotent payment request: key={} paymentId={}", idempotencyKey, existing.get().getId());
            return existing.get();
        }

        PaymentMethod method;
        try { method = PaymentMethod.valueOf(methodStr.toUpperCase()); }
        catch (Exception e) { method = PaymentMethod.VNPAY; }

        // A real PSP would return its hosted checkout URL here; we send the customer to the mock PSP page.
        String pspProvider = method.name();
        String paymentUrl  = checkoutUrl.forBooking(bookingId);

        Payment payment = Payment.initiate(bookingId, customerId, amount, currency,
            method, pspProvider, paymentUrl, idempotencyKey,
            expiresAt != null ? expiresAt : Instant.now().plus(DEFAULT_SESSION));
        paymentRepo.save(payment);

        publisher.publishAll(List.of(new PaymentInitiatedEvent(
            UUID.randomUUID(), payment.getId(), bookingId,
            customerId, amount, currency, method.name(), paymentUrl, Instant.now()
        )));

        log.info("Payment initiated: paymentId={} bookingId={} amount={}", payment.getId(), bookingId, amount);
        return payment;
    }

    /**
     * Apply a verified PSP callback. Redelivery of the outcome already recorded is a no-op;
     * an outcome that contradicts a final state is a conflict.
     */
    public Payment handleWebhook(PspWebhook hook) {
        Payment payment = paymentRepo.findById(hook.paymentId())
            .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + hook.paymentId()));
        if (hook.amount() != payment.getAmount())
            throw new BusinessException("AMOUNT_MISMATCH",
                "Webhook amount " + hook.amount() + " does not match payment amount " + payment.getAmount());

        PaymentStatus target = hook.status() == PspWebhook.Outcome.SUCCESS ? PaymentStatus.COMPLETED : PaymentStatus.FAILED;
        if (payment.getStatus() == target) {
            log.info("Duplicate PSP webhook ignored: paymentId={} status={}", payment.getId(), target);
            return payment;
        }
        if (payment.getStatus() != PaymentStatus.PENDING)
            throw new PaymentStateConflictException(
                "Payment " + payment.getId() + " is " + payment.getStatus() + ", cannot apply " + hook.status());

        if (target == PaymentStatus.COMPLETED) {
            payment.complete(hook.pspTransactionId());
            paymentRepo.save(payment);
            publisher.publishAll(List.of(new PaymentCompletedEvent(
                UUID.randomUUID(), payment.getId(), payment.getBookingId(),
                payment.getCustomerId(), payment.getAmount(), payment.getCurrency(),
                payment.getMethod().name(), Instant.now()
            )));
            log.info("Payment completed: paymentId={} bookingId={}", payment.getId(), payment.getBookingId());
        } else {
            String reason = hook.reason() != null ? hook.reason() : "Payment failed";
            payment.fail(reason);
            paymentRepo.save(payment);
            publisher.publishAll(List.of(new PaymentFailedEvent(
                UUID.randomUUID(), payment.getId(), payment.getBookingId(), reason, Instant.now()
            )));
            log.info("Payment failed: paymentId={} reason={}", payment.getId(), reason);
        }
        return payment;
    }

    /** Initiate refund (called by Saga compensation). */
    public Refund initiateRefund(UUID paymentId, UUID bookingId, long refundAmount,
                                  String reason, String idempotencyKey) {
        var existing = refundRepo.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) return existing.get();

        Payment payment = paymentRepo.findById(paymentId)
            .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + paymentId));
        if (payment.getStatus() != PaymentStatus.COMPLETED)
            throw new BusinessException("PAYMENT_NOT_COMPLETED", "Cannot refund non-completed payment");

        Refund refund = Refund.builder()
            .paymentId(paymentId)
            .bookingId(bookingId)
            .amount(refundAmount)
            .reason(reason)
            .idempotencyKey(idempotencyKey)
            .build();
        refundRepo.save(refund);

        // Simulate immediate refund completion (in production, call PSP refund API)
        refund.complete("SIMULATED-REFUND-" + UUID.randomUUID());
        refundRepo.save(refund);

        publisher.publishAll(List.of(new PaymentFailedEvent(
            UUID.randomUUID(), paymentId, bookingId, "Refunded: " + reason, Instant.now()
        )));
        return refund;
    }

    public Payment cancelPayment(UUID paymentId, String reason) {
        Payment payment = paymentRepo.findById(paymentId)
            .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + paymentId));
        if (!payment.cancel(reason)) {
            log.info("Payment {} already cancelled, ignoring repeated cancel", paymentId);
            return payment;
        }
        paymentRepo.save(payment);

        publisher.publishAll(List.of(new PaymentFailedEvent(
            UUID.randomUUID(), payment.getId(), payment.getBookingId(), reason, Instant.now()
        )));
        return payment;
    }

    @Transactional(readOnly = true)
    public Payment getByBookingId(UUID bookingId) {
        return paymentRepo.findByBookingId(bookingId)
            .orElseThrow(() -> new ResourceNotFoundException("Payment not found for booking: " + bookingId));
    }

    @Transactional(readOnly = true)
    public Payment getById(UUID paymentId) {
        return paymentRepo.findById(paymentId)
            .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + paymentId));
    }
}
