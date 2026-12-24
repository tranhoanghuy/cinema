package com.cinetix.payment.infrastructure.psp;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;

/**
 * PSP webhook signature: {@code t=<epoch seconds>,v1=<hex HMAC-SHA256(secret, t + "." + rawBody)>}.
 * The timestamp is inside the MAC so a captured request can only be replayed within {@code tolerance}.
 */
public class WebhookSignature {

    public static final String HEADER = "X-PSP-Signature";
    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;
    private final Duration tolerance;
    private final Clock clock;

    public WebhookSignature(String secret, Duration tolerance, Clock clock) {
        if (secret == null || secret.isBlank())
            throw new IllegalArgumentException("PSP webhook secret must be set");
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM);
        this.tolerance = tolerance;
        this.clock = clock;
    }

    public String sign(byte[] body) {
        long t = clock.instant().getEpochSecond();
        return "t=" + t + ",v1=" + HexFormat.of().formatHex(mac(t, body));
    }

    public void verify(String header, byte[] body) {
        if (header == null || header.isBlank()) throw new InvalidSignatureException("missing signature header");

        Long t = null;
        byte[] given = null;
        for (String part : header.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) throw new InvalidSignatureException("malformed signature header");
            try {
                switch (kv[0]) {
                    case "t" -> t = Long.parseLong(kv[1]);
                    case "v1" -> given = HexFormat.of().parseHex(kv[1]);
                    default -> { /* ignore unknown fields so the scheme can grow */ }
                }
            } catch (IllegalArgumentException e) {
                throw new InvalidSignatureException("malformed signature header");
            }
        }
        if (t == null || given == null) throw new InvalidSignatureException("malformed signature header");

        long skew = Math.abs(clock.instant().getEpochSecond() - t);
        if (skew > tolerance.toSeconds()) throw new InvalidSignatureException("timestamp outside tolerance");

        if (!MessageDigest.isEqual(mac(t, body), given)) throw new InvalidSignatureException("signature mismatch");
    }

    private byte[] mac(long t, byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            mac.update((t + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
