package com.cinetix.payment.config;

import com.cinetix.payment.application.CheckoutUrl;
import com.cinetix.payment.infrastructure.psp.WebhookSender;
import com.cinetix.payment.infrastructure.psp.WebhookSignature;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PspConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration.class))
        .withUserConfiguration(PspConfig.class)
        .withPropertyValues("cinetix.payment.webhook.secret=s3cret");

    @Test
    void defaults_mockPspOff_checkoutPointsAtFrontendPage() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(WebhookSignature.class).doesNotHaveBean(WebhookSender.class);
            UUID booking = UUID.randomUUID();
            assertThat(ctx.getBean(CheckoutUrl.class).forBooking(booking)).isEqualTo("/mock-psp/booking/" + booking);
        });
    }

    @Test
    void mockPspEnabled_registersSender() {
        runner.withPropertyValues("cinetix.payment.mock-psp.enabled=true",
                "cinetix.payment.mock-psp.webhook-url=http://localhost:8086/api/v1/payments/webhook")
            .run(ctx -> assertThat(ctx).hasSingleBean(WebhookSender.class));
    }

    @Test
    void missingSecret_failsStartup() {
        new ApplicationContextRunner().withUserConfiguration(PspConfig.class)
            .run(ctx -> assertThat(ctx).hasFailed());
    }
}
