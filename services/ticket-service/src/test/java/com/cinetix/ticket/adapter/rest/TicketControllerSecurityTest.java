package com.cinetix.ticket.adapter.rest;

import com.cinetix.common.exception.ResourceNotFoundException;
import com.cinetix.ticket.application.TicketApplicationService;
import com.cinetix.ticket.domain.model.Ticket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TicketControllerSecurityTest {

    private final UUID owner = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID ticketId = UUID.randomUUID();

    private TicketApplicationService service;

    @BeforeEach
    void setUp() {
        service = mock(TicketApplicationService.class);
        when(service.getByBookingId(bookingId)).thenReturn(List.of(
            Ticket.builder().id(ticketId).bookingId(bookingId).customerId(owner).build()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void owner_canReadTicketsOfOwnBooking() {
        signIn(owner);
        assertThat(new TicketController(service).getByBooking(bookingId).getBody().getData()).hasSize(1);
    }

    @Test
    void otherCustomer_getsNotFound() {
        signIn(UUID.randomUUID(), "CUSTOMER");
        assertThatThrownBy(() -> new TicketController(service).getByBooking(bookingId))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void admin_canReadAnyBookingsTickets() {
        signIn(UUID.randomUUID(), "ADMIN");
        assertThat(new TicketController(service).getByBooking(bookingId).getBody().getData()).hasSize(1);
    }

    @Test
    void bookingWithoutTickets_returnsEmpty() {
        signIn(UUID.randomUUID());
        assertThat(new TicketController(service).getByBooking(UUID.randomUUID()).getBody().getData()).isEmpty();
    }

    @Test
    void validate_isForStaffAndAdminOnly() {
        withSecuredController(controller -> {
            signIn(owner, "CUSTOMER");
            assertThatThrownBy(() -> controller.validate(ticketId)).isInstanceOf(AccessDeniedException.class);
            verify(service, never()).validateAndUse(ticketId);

            signIn(UUID.randomUUID(), "STAFF");
            controller.validate(ticketId);
            signIn(UUID.randomUUID(), "ADMIN");
            controller.validate(ticketId);
        });
    }

    private void withSecuredController(java.util.function.Consumer<TicketController> test) {
        new ApplicationContextRunner()
            .withUserConfiguration(MethodSecurity.class)
            .withBean(TicketController.class, () -> new TicketController(service))
            .run(ctx -> test.accept(ctx.getBean(TicketController.class)));
    }

    @Configuration
    @EnableMethodSecurity
    static class MethodSecurity {}

    private static void signIn(UUID userId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
            Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
    }
}
