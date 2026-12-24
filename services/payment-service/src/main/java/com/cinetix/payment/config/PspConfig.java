package com.cinetix.payment.config;

import com.cinetix.payment.application.CheckoutUrl;
import com.cinetix.payment.infrastructure.psp.HttpWebhookSender;
import com.cinetix.payment.infrastructure.psp.WebhookSender;
import com.cinetix.payment.infrastructure.psp.WebhookSignature;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Clock;

@Configuration
@EnableConfigurationProperties(PaymentProperties.class)
public class PspConfig {

    @Bean
    CheckoutUrl checkoutUrl(PaymentProperties props) {
        return new CheckoutUrl(props.checkoutUrl());
    }

    @Bean
    WebhookSignature webhookSignature(PaymentProperties props) {
        return new WebhookSignature(props.webhook().secret(), props.webhook().tolerance(), Clock.systemUTC());
    }

    @Bean
    @ConditionalOnProperty(prefix = "cinetix.payment.mock-psp", name = "enabled", havingValue = "true")
    WebhookSender mockPspWebhookSender(RestClient.Builder builder, PaymentProperties props) {
        return new HttpWebhookSender(builder.build(), props.mockPsp().webhookUrl());
    }
}
