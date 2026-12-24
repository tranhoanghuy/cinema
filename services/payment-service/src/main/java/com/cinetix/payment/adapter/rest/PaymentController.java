package com.cinetix.payment.adapter.rest;

import com.cinetix.common.web.ApiResponse;
import com.cinetix.security.CurrentUser;
import com.cinetix.payment.application.PaymentApplicationService;
import com.cinetix.payment.domain.model.Payment;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentApplicationService appService;

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<PaymentDto>> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(toDto(owned(appService.getById(id)))));
    }

    @GetMapping("/booking/{bookingId}")
    public ResponseEntity<ApiResponse<PaymentDto>> getByBooking(@PathVariable UUID bookingId) {
        return ResponseEntity.ok(ApiResponse.success(toDto(owned(appService.getByBookingId(bookingId)))));
    }

    private static Payment owned(Payment p) {
        CurrentUser.requireOwnerOr(p.getCustomerId(), "Payment", "ADMIN");
        return p;
    }

    private PaymentDto toDto(Payment p) {
        return new PaymentDto(p.getId(), p.getBookingId(), p.getAmount(), p.getCurrency(),
            p.getStatus().name(), p.getMethod().name(), p.getPaymentUrl(), p.getExpiresAt());
    }

    public record PaymentDto(UUID id, UUID bookingId, long amount, String currency,
                              String status, String method, String paymentUrl, Instant expiresAt) {}
}
