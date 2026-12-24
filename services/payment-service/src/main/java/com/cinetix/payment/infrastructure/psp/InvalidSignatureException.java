package com.cinetix.payment.infrastructure.psp;

/** The webhook could not be proven to come from the PSP. Mapped to 401; the reason is only logged. */
public class InvalidSignatureException extends RuntimeException {
    public InvalidSignatureException(String reason) {
        super(reason);
    }
}
