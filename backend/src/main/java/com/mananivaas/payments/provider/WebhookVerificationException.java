package com.mananivaas.payments.provider;

/** A webhook that failed signature, timestamp or format checks. Never stored, never processed. */
public class WebhookVerificationException extends RuntimeException {
    private final String code;

    public WebhookVerificationException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
