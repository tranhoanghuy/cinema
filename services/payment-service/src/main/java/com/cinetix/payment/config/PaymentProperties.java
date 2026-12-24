package com.cinetix.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties(prefix = "cinetix.payment")
public record PaymentProperties(
    @DefaultValue("/mock-psp/booking/{bookingId}") String checkoutUrl,
    @DefaultValue Webhook webhook,
    @DefaultValue MockPsp mockPsp) {

    public record Webhook(String secret, @DefaultValue("5m") Duration tolerance) {}

    public record MockPsp(@DefaultValue("false") boolean enabled, String webhookUrl) {}
}
