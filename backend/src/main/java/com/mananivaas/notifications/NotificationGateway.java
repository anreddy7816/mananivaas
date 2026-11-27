package com.mananivaas.notifications;

/** Port for outbound email. SMS/WhatsApp adapters are P1 and need provider approval. */
public interface NotificationGateway {
    /** @return true if handed to the transport */
    boolean send(OutboundMessage message);
}
