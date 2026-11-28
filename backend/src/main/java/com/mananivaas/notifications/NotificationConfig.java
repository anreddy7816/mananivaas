package com.mananivaas.notifications;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

@Configuration
public class NotificationConfig {
    private static final Logger log = LoggerFactory.getLogger(NotificationConfig.class);

    /** SMTP (Mailpit in local Compose; a real provider only after privacy review). */
    @Bean
    @ConditionalOnProperty(prefix = "spring.mail", name = "host")
    NotificationGateway smtpNotificationGateway(JavaMailSender sender, @Value("${app.mail.from:no-reply@myapartment.test}") String from) {
        return message -> {
            MessageTemplates.Rendered r = MessageTemplates.render(message);
            SimpleMailMessage mail = new SimpleMailMessage();
            mail.setFrom(from);
            mail.setTo(message.toEmail());
            mail.setSubject(r.subject());
            mail.setText(r.body());
            try {
                sender.send(mail);
                return true;
            } catch (MailException e) {
                log.warn("Email send failed for {}: {}", message, e.getClass().getSimpleName());
                return false;
            }
        };
    }

    /** Default when no SMTP is configured (tests, bare local runs). Never logs message content. */
    @Bean
    @ConditionalOnMissingBean(NotificationGateway.class)
    InMemoryNotificationGateway inMemoryNotificationGateway() {
        return new InMemoryNotificationGateway();
    }

    public static class InMemoryNotificationGateway implements NotificationGateway {
        private final List<OutboundMessage> sent = Collections.synchronizedList(new ArrayList<>());

        @Override
        public boolean send(OutboundMessage message) {
            sent.add(message);
            log.info("Mock notification queued: {}", message);
            return true;
        }

        public List<OutboundMessage> sent() {
            return List.copyOf(sent);
        }

        public void clear() {
            sent.clear();
        }
    }
}
