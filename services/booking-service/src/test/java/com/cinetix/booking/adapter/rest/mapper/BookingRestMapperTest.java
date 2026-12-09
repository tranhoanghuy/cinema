package com.cinetix.booking.adapter.rest.mapper;

import com.cinetix.booking.adapter.rest.dto.request.CreateBookingRequest;
import com.cinetix.booking.application.dto.command.CreateBookingCommand;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BookingRestMapperTest {

    @Test
    void toCommand_keepsOnlyComboIntent_andDropsClientPrice() {
        UUID comboId = UUID.randomUUID();
        var req = new CreateBookingRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            List.of(new CreateBookingRequest.SeatRequest(UUID.randomUUID(), "A1", "STANDARD", 100_000)),
            "VNPAY", null,
            List.of(new CreateBookingRequest.ComboItem(comboId, "Combo 1", 3, 1L))); // tampered price

        CreateBookingCommand cmd = new BookingRestMapper().toCommand(req, UUID.randomUUID());

        assertThat(cmd.combos()).containsExactly(new CreateBookingCommand.ComboOrder(comboId, 3));
    }
}
