package com.cinetix.payment.infrastructure.psp;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookSignatureTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
    private static final byte[] BODY = "{\"paymentId\":\"p1\",\"status\":\"SUCCESS\"}".getBytes(StandardCharsets.UTF_8);

    private final WebhookSignature signer = at(NOW, "secret-a");

    @Test
    void acceptsItsOwnSignature() {
        String header = signer.sign(BODY);
        assertThatCode(() -> signer.verify(header, BODY)).doesNotThrowAnyException();
    }

    @Test
    void rejectsTamperedBody() {
        String header = signer.sign(BODY);
        byte[] tampered = "{\"paymentId\":\"p2\",\"status\":\"SUCCESS\"}".getBytes(StandardCharsets.UTF_8);
        assertRejected(header, tampered);
    }

    @Test
    void rejectsSignatureMadeWithAnotherSecret() {
        String header = at(NOW, "secret-b").sign(BODY);
        assertRejected(header, BODY);
    }

    @Test
    void rejectsTimestampOutsideTolerance() {
        String old = at(NOW.minus(Duration.ofMinutes(6)), "secret-a").sign(BODY);
        String future = at(NOW.plus(Duration.ofMinutes(6)), "secret-a").sign(BODY);
        assertRejected(old, BODY);
        assertRejected(future, BODY);
    }

    @Test
    void acceptsTimestampInsideTolerance() {
        String header = at(NOW.minus(Duration.ofMinutes(4)), "secret-a").sign(BODY);
        assertThatCode(() -> signer.verify(header, BODY)).doesNotThrowAnyException();
    }

    @Test
    void rejectsTimestampSwappedIntoValidSignature() {
        // The timestamp is part of the signed payload, so it cannot be refreshed to dodge the replay window.
        String header = at(NOW.minus(Duration.ofMinutes(10)), "secret-a").sign(BODY);
        String v1 = header.substring(header.indexOf("v1="));
        assertRejected("t=" + NOW.getEpochSecond() + "," + v1, BODY);
    }

    @Test
    void rejectsMissingOrMalformedHeader() {
        assertRejected(null, BODY);
        assertRejected("", BODY);
        assertRejected("garbage", BODY);
        assertRejected("t=abc,v1=00", BODY);
        assertRejected("t=" + NOW.getEpochSecond(), BODY);
        assertRejected("t=" + NOW.getEpochSecond() + ",v1=not-hex", BODY);
    }

    private void assertRejected(String header, byte[] body) {
        assertThatThrownBy(() -> signer.verify(header, body)).isInstanceOf(InvalidSignatureException.class);
    }

    private static WebhookSignature at(Instant now, String secret) {
        return new WebhookSignature(secret, Duration.ofMinutes(5), Clock.fixed(now, ZoneOffset.UTC));
    }
}
