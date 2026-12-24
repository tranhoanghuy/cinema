package com.cinetix.payment.adapter.rest;

import com.cinetix.common.web.ApiResponse;
import com.cinetix.payment.application.PaymentApplicationService;
import com.cinetix.payment.application.PaymentStateConflictException;
import com.cinetix.payment.application.PspWebhook;
import com.cinetix.payment.infrastructure.psp.InvalidSignatureException;
import com.cinetix.payment.infrastructure.psp.WebhookSignature;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;

/**
 * PSP callback. Public at the gateway and in this service: the HMAC signature, not a JWT, proves the sender.
 * The raw body is verified before it is parsed.
 */
@RestController
@RequestMapping("/api/v1/payments/webhook")
@RequiredArgsConstructor
@Slf4j
public class PaymentWebhookController {

    private final PaymentApplicationService appService;
    private final WebhookSignature signature;
    private final ObjectMapper objectMapper;

    @PostMapping
    public ResponseEntity<ApiResponse<Void>> receive(
        @RequestHeader(value = WebhookSignature.HEADER, required = false) String signatureHeader,
        @RequestBody byte[] body) {
        signature.verify(signatureHeader, body);

        PspWebhook hook;
        try {
            hook = objectMapper.readValue(body, PspWebhook.class);
        } catch (IOException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error("INVALID_WEBHOOK", "Unreadable webhook body"));
        }
        if (hook.paymentId() == null || hook.status() == null)
            return ResponseEntity.badRequest().body(ApiResponse.error("INVALID_WEBHOOK", "paymentId and status are required"));

        appService.handleWebhook(hook);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @ExceptionHandler(InvalidSignatureException.class)
    ResponseEntity<ApiResponse<Void>> onBadSignature(InvalidSignatureException e) {
        log.warn("Rejected PSP webhook: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
            .body(ApiResponse.error("INVALID_SIGNATURE", "Webhook signature is invalid"));
    }

    @ExceptionHandler(PaymentStateConflictException.class)
    ResponseEntity<ApiResponse<Void>> onConflict(PaymentStateConflictException e) {
        log.warn("PSP webhook conflicts with payment state: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error("PAYMENT_STATE_CONFLICT", e.getMessage()));
    }
}
