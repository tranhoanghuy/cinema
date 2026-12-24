package com.cinetix.payment.adapter.rest;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.common.web.ApiResponse;
import com.cinetix.payment.application.PaymentApplicationService;
import com.cinetix.payment.application.PspWebhook;
import com.cinetix.payment.application.PspWebhook.Outcome;
import com.cinetix.payment.domain.model.Payment;
import com.cinetix.payment.domain.model.PaymentStatus;
import com.cinetix.payment.infrastructure.psp.WebhookSender;
import com.cinetix.payment.infrastructure.psp.WebhookSignature;
import com.cinetix.security.CurrentUser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.time.Instant;
import java.util.UUID;

/**
 * Demo stand-in for a PSP's hosted checkout. The customer picks an outcome; this endpoint signs the
 * webhook server-side (the secret never reaches the browser) and delivers it to the real webhook endpoint.
 * Only present when {@code cinetix.payment.mock-psp.enabled=true}.
 */
@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "cinetix.payment.mock-psp", name = "enabled", havingValue = "true")
public class MockCheckoutController {

    private final PaymentApplicationService appService;
    private final WebhookSignature signature;
    private final WebhookSender sender;
    private final ObjectMapper objectMapper;

    @PostMapping("/{id}/mock-checkout")
    public ResponseEntity<ApiResponse<Void>> checkout(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        Payment payment = appService.getById(id);
        CurrentUser.requireOwnerOr(payment.getCustomerId(), "Payment");
        if (payment.getStatus() != PaymentStatus.PENDING) {
            // Cancelled with its booking (B-22), or already settled: the hosted page is closed.
            throw new BusinessException("PAYMENT_CLOSED", "Phiên thanh toán đã đóng");
        }
        if (payment.isExpired(Instant.now())) {
            // A real PSP closes its hosted page at the deadline booking gave (B-45).
            throw new BusinessException("PAYMENT_EXPIRED", "Phiên thanh toán đã hết hạn, vui lòng đặt vé lại");
        }

        Outcome outcome;
        try {
            outcome = Outcome.valueOf(body.getOrDefault("outcome", "").toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException("INVALID_OUTCOME", "outcome must be SUCCESS or FAILED");
        }

        PspWebhook hook = new PspWebhook(id, outcome, payment.getAmount(), "MOCK-" + UUID.randomUUID(),
            outcome == Outcome.FAILED ? "Declined by mock PSP" : null);
        byte[] json;
        try {
            json = objectMapper.writeValueAsBytes(hook);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize webhook", e);
        }

        int status = sender.send(json, signature.sign(json));
        return ResponseEntity.status(status).body(status < 300
            ? ApiResponse.success(null)
            : ApiResponse.error("WEBHOOK_REJECTED", "Payment service answered " + status));
    }
}
