package com.cinetix.payment.infrastructure.psp;

/** Delivers a signed webhook the way the PSP would. Returns the HTTP status the receiver answered with. */
@FunctionalInterface
public interface WebhookSender {
    int send(byte[] body, String signatureHeader);
}
