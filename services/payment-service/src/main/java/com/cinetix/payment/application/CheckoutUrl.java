package com.cinetix.payment.application;

import java.util.UUID;

/** Where the customer is sent to pay. {@code {bookingId}} in the template is replaced. */
public record CheckoutUrl(String template) {
    public String forBooking(UUID bookingId) {
        return template.replace("{bookingId}", bookingId.toString());
    }
}
