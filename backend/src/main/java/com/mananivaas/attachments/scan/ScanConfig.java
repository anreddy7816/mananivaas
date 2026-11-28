package com.mananivaas.attachments.scan;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ScanConfig {

    /** ClamAV daemon; with mode {@code none} no scanner is ever called (files stay NOT_SCANNED). */
    @Bean
    @ConditionalOnMissingBean(MalwareScanner.class)
    MalwareScanner malwareScanner(ScanProperties props) {
        if (!props.enabled()) {
            return content -> MalwareScanner.Result.error("SCANNING_DISABLED");
        }
        if (!"clamd".equals(props.mode())) {
            throw new IllegalStateException("app.attachments.scan.mode must be 'clamd' or 'none'");
        }
        return new ClamdScanner(props);
    }
}
