package com.cinetix.booking.adapter.rest;

import com.cinetix.booking.adapter.rest.mapper.BookingRestMapper;
import com.cinetix.booking.application.dto.query.BookingDetailDto;
import com.cinetix.booking.domain.model.valueobject.BookingId;
import com.cinetix.booking.domain.port.inbound.CancelBookingUseCase;
import com.cinetix.booking.domain.port.inbound.CreateBookingUseCase;
import com.cinetix.booking.domain.port.inbound.GetBookingUseCase;
import com.cinetix.common.exception.ResourceNotFoundException;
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

class BookingControllerOwnershipTest {

    private final UUID owner = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();

    private BookingController controller;

    @BeforeEach
    void setUp() {
        GetBookingUseCase getBooking = mock(GetBookingUseCase.class);
        BookingDetailDto detail = mock(BookingDetailDto.class);
        when(detail.customerId()).thenReturn(owner);
        when(getBooking.findById(BookingId.of(bookingId))).thenReturn(detail);
        controller = new BookingController(mock(CreateBookingUseCase.class), mock(CancelBookingUseCase.class),
            getBooking, mock(BookingRestMapper.class));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void owner_canReadBooking() {
        Jwt jwt = signIn(owner);
        assertThat(controller.getBooking(bookingId, jwt).isSuccess()).isTrue();
    }

    @Test
    void otherCustomer_getsNotFound() {
        Jwt jwt = signIn(UUID.randomUUID(), "CUSTOMER");
        assertThatThrownBy(() -> controller.getBooking(bookingId, jwt)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void admin_canReadAnyBooking() {
        Jwt jwt = signIn(UUID.randomUUID(), "ADMIN");
        assertThat(controller.getBooking(bookingId, jwt).isSuccess()).isTrue();
    }

    private static Jwt signIn(UUID userId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
            Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
        return jwt;
    }
}
