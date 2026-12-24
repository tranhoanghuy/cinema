package com.cinetix.payment.adapter.rest;

import com.cinetix.common.exception.BusinessException;
import com.cinetix.common.exception.ResourceNotFoundException;
import com.cinetix.payment.application.PaymentApplicationService;
import com.cinetix.payment.application.PspWebhook;
import com.cinetix.payment.domain.model.Payment;
import com.cinetix.payment.domain.model.PaymentMethod;
import com.cinetix.payment.infrastructure.psp.WebhookSender;
import com.cinetix.payment.infrastructure.psp.WebhookSignature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MockCheckoutControllerTest {

    private final UUID owner = UUID.randomUUID();
    private final UUID paymentId = UUID.randomUUID();
    private final ObjectMapper mapper = new ObjectMapper();
    private final WebhookSignature signature = new WebhookSignature("secret", Duration.ofMinutes(5), Clock.systemUTC());
    private final AtomicReference<byte[]> sentBody = new AtomicReference<>();
    private final AtomicReference<String> sentHeader = new AtomicReference<>();
    private MockCheckoutController controller;

    @BeforeEach
    void setUp() {
        PaymentApplicationService service = mock(PaymentApplicationService.class);
        Payment payment = Payment.initiate(UUID.randomUUID(), owner, 120_000, "VND",
            PaymentMethod.VNPAY, "VNPAY", "/mock-psp", "key", Instant.now().plusSeconds(540));
        when(service.getById(paymentId)).thenReturn(payment);
        WebhookSender sender = (body, header) -> {
            sentBody.set(body);
            sentHeader.set(header);
            return 200;
        };
        controller = new MockCheckoutController(service, signature, sender, mapper);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void sendsWebhookThatPassesVerification() throws Exception {
        signIn(owner);

        int status = controller.checkout(paymentId, Map.of("outcome", "SUCCESS")).getStatusCode().value();

        assertThat(status).isEqualTo(200);
        assertThatCode(() -> signature.verify(sentHeader.get(), sentBody.get())).doesNotThrowAnyException();
        PspWebhook hook = mapper.readValue(sentBody.get(), PspWebhook.class);
        assertThat(hook.paymentId()).isEqualTo(paymentId);
        assertThat(hook.status()).isEqualTo(PspWebhook.Outcome.SUCCESS);
        assertThat(hook.amount()).isEqualTo(120_000);
    }

    @Test
    void failedOutcome_isForwarded() throws Exception {
        signIn(owner);
        controller.checkout(paymentId, Map.of("outcome", "FAILED"));
        assertThat(mapper.readValue(sentBody.get(), PspWebhook.class).status()).isEqualTo(PspWebhook.Outcome.FAILED);
    }

    @Test
    void webhookRejection_isPassedBack() {
        signIn(owner);
        controller = new MockCheckoutController(mockServiceReturningPayment(), signature, (b, h) -> 409, mapper);
        assertThat(controller.checkout(paymentId, Map.of("outcome", "FAILED")).getStatusCode().value()).isEqualTo(409);
    }

    @Test
    void expiredSession_isRefused_andNoWebhookIsSent() {
        // Like a real PSP closing its hosted page: no charge after the deadline booking gave (B-45).
        signIn(owner);
        PaymentApplicationService service = mock(PaymentApplicationService.class);
        when(service.getById(paymentId)).thenReturn(Payment.initiate(UUID.randomUUID(), owner, 120_000, "VND",
            PaymentMethod.VNPAY, "VNPAY", "/mock-psp", "key", Instant.now().minusSeconds(1)));
        controller = new MockCheckoutController(service, signature, (b, h) -> { sentBody.set(b); return 200; }, mapper);

        assertThatThrownBy(() -> controller.checkout(paymentId, Map.of("outcome", "SUCCESS")))
            .isInstanceOf(BusinessException.class)
            .satisfies(e -> assertThat(((BusinessException) e).getErrorCode()).isEqualTo("PAYMENT_EXPIRED"));
        assertThat(sentBody.get()).isNull();
    }

    @Test
    void closedPayment_isRefused_andNoWebhookIsSent() {
        // B-22: after the customer cancelled, the demo PSP page must not charge them.
        signIn(owner);
        Payment cancelled = Payment.initiate(UUID.randomUUID(), owner, 120_000, "VND",
            PaymentMethod.VNPAY, "VNPAY", "/mock-psp", "key", Instant.now().plusSeconds(300));
        cancelled.cancel("Cancelled by customer");
        PaymentApplicationService service = mock(PaymentApplicationService.class);
        when(service.getById(paymentId)).thenReturn(cancelled);
        controller = new MockCheckoutController(service, signature, (b, h) -> { sentBody.set(b); return 200; }, mapper);

        assertThatThrownBy(() -> controller.checkout(paymentId, Map.of("outcome", "SUCCESS")))
            .isInstanceOf(BusinessException.class)
            .satisfies(e -> assertThat(((BusinessException) e).getErrorCode()).isEqualTo("PAYMENT_CLOSED"));
        assertThat(sentBody.get()).isNull();
    }

    @Test
    void otherCustomer_cannotPayForSomeoneElse() {
        signIn(UUID.randomUUID());
        assertThatThrownBy(() -> controller.checkout(paymentId, Map.of("outcome", "SUCCESS")))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThat(sentBody.get()).isNull();
    }

    private PaymentApplicationService mockServiceReturningPayment() {
        PaymentApplicationService service = mock(PaymentApplicationService.class);
        when(service.getById(paymentId)).thenReturn(Payment.initiate(UUID.randomUUID(), owner, 120_000, "VND",
            PaymentMethod.VNPAY, "VNPAY", "/mock-psp", "key", Instant.now().plusSeconds(540)));
        return service;
    }

    private static void signIn(UUID userId) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
}
