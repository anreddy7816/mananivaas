package com.mananivaas.attachments.scan;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code mode}: {@code clamd} (default; scan with a ClamAV daemon, serve only CLEAN files) or {@code none} (dev/test only:
 * files stay NOT_SCANNED and are served as before).
 */
@ConfigurationProperties("app.attachments.scan")
public record ScanProperties(String mode, String host, Integer port, Duration timeout, Integer maxAttempts) {
    public ScanProperties {
        mode = mode == null || mode.isBlank() ? "clamd" : mode.trim().toLowerCase();
        host = host == null || host.isBlank() ? "localhost" : host;
        port = port == null ? 3310 : port;
        timeout = timeout == null ? Duration.ofSeconds(15) : timeout;
        maxAttempts = maxAttempts == null ? 8 : maxAttempts;
    }

    public boolean enabled() {
        return !"none".equals(mode);
    }
}
