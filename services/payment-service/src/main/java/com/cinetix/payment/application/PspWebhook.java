package com.cinetix.payment.application;

import java.util.UUID;

/** A verified PSP callback. Only built after the signature check has passed. */
public record PspWebhook(UUID paymentId, Outcome status, long amount, String pspTransactionId, String reason) {
    public enum Outcome { SUCCESS, FAILED }
}
