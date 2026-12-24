package com.cinetix.payment.adapter.rest;

import com.cinetix.common.web.GlobalExceptionHandler;
import com.cinetix.payment.application.PaymentApplicationService;
import com.cinetix.payment.application.PaymentStateConflictException;
import com.cinetix.payment.application.PspWebhook;
import com.cinetix.payment.infrastructure.psp.WebhookSignature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PaymentWebhookControllerTest {

    private final PaymentApplicationService service = mock(PaymentApplicationService.class);
    private final WebhookSignature signature = new WebhookSignature("secret", Duration.ofMinutes(5), Clock.systemUTC());
    private final UUID paymentId = UUID.randomUUID();
    private final String body = "{\"paymentId\":\"" + paymentId + "\",\"status\":\"SUCCESS\",\"amount\":100000,"
        + "\"pspTransactionId\":\"tx-1\"}";
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
            .standaloneSetup(new PaymentWebhookController(service, signature, new ObjectMapper()))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }

    @Test
    void validSignature_reachesService() throws Exception {
        send(body, signature.sign(bytes(body))).andExpect(status().isOk());
        verify(service).handleWebhook(new PspWebhook(paymentId, PspWebhook.Outcome.SUCCESS, 100_000, "tx-1", null));
    }

    @Test
    void missingSignature_is401_andServiceUntouched() throws Exception {
        mvc.perform(post("/api/v1/payments/webhook").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void signatureForDifferentBody_is401() throws Exception {
        String other = body.replace("100000", "1");
        send(other, signature.sign(bytes(body))).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void wrongSecret_is401() throws Exception {
        String forged = new WebhookSignature("guess", Duration.ofMinutes(5), Clock.systemUTC()).sign(bytes(body));
        send(body, forged).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void conflict_is409() throws Exception {
        when(service.handleWebhook(any())).thenThrow(new PaymentStateConflictException("already completed"));
        send(body, signature.sign(bytes(body))).andExpect(status().isConflict());
    }

    @Test
    void signedButUnparseableBody_is400() throws Exception {
        String junk = "{\"paymentId\":\"not-a-uuid\"}";
        send(junk, signature.sign(bytes(junk))).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    private org.springframework.test.web.servlet.ResultActions send(String content, String sig) throws Exception {
        return mvc.perform(post("/api/v1/payments/webhook")
            .contentType(MediaType.APPLICATION_JSON)
            .header(WebhookSignature.HEADER, sig)
            .content(content));
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
