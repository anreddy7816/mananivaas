package com.mananivaas.notifications;

import java.util.Map;

/** A rendered-at-send-time message. {@code params} may contain secrets (links) and must never be logged. */
public record OutboundMessage(String toEmail, TemplateKey template, String locale, Map<String, String> params) {

    public enum TemplateKey { INVITATION, PASSWORD_RESET, RECEIPT_ISSUED, DUES_REMINDER, NOTICE_PUBLISHED }

    @Override
    public String toString() {
        return "OutboundMessage[template=" + template + ", locale=" + locale + "]";
    }
}
