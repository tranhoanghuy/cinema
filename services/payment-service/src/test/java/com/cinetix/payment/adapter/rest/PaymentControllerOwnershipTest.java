package com.cinetix.payment.adapter.rest;

import com.cinetix.common.exception.ResourceNotFoundException;
import com.cinetix.payment.application.PaymentApplicationService;
import com.cinetix.payment.domain.model.Payment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentControllerOwnershipTest {

    private final UUID owner = UUID.randomUUID();
    private final UUID paymentId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();

    private PaymentController controller;

    @BeforeEach
    void setUp() {
        PaymentApplicationService service = mock(PaymentApplicationService.class);
        Payment payment = Payment.initiate(bookingId, owner, 100_000, "VND",
            com.cinetix.payment.domain.model.PaymentMethod.VNPAY, "mock", "http://psp", "key", java.time.Instant.now().plusSeconds(540));
        when(service.getById(paymentId)).thenReturn(payment);
        when(service.getByBookingId(bookingId)).thenReturn(payment);
        controller = new PaymentController(service);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void owner_canReadPayment() {
        signIn(owner);
        assertThat(controller.getById(paymentId).getStatusCode().value()).isEqualTo(200);
        assertThat(controller.getByBooking(bookingId).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void otherCustomer_getsNotFound() {
        signIn(UUID.randomUUID(), "CUSTOMER");
        assertThatThrownBy(() -> controller.getById(paymentId)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.getByBooking(bookingId)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void admin_canReadAnyPayment() {
        signIn(UUID.randomUUID(), "ADMIN");
        assertThat(controller.getById(paymentId).getStatusCode().value()).isEqualTo(200);
    }

    private static void signIn(UUID userId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
            Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
    }
}
