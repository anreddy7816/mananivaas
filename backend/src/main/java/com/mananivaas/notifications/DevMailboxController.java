package com.mananivaas.notifications;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.security.CurrentUser;
import com.mananivaas.identity.UserRepository;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Local development only (profile {@code dev}, and only when no SMTP server is configured so the
 * in-memory gateway is active): lets the platform super admin read messages "sent" in this process,
 * e.g. invitation links for the end-to-end test. It plays the role Mailpit has in Docker Compose.
 * Never present in production profiles.
 */
@Tag(name = "Development")
@RestController
@Profile("dev")
public class DevMailboxController {

    public record Message(String to, String template, String locale, Map<String, String> params) {
    }

    private final ObjectProvider<NotificationConfig.InMemoryNotificationGateway> mailbox;
    private final UserRepository users;

    public DevMailboxController(ObjectProvider<NotificationConfig.InMemoryNotificationGateway> mailbox, UserRepository users) {
        this.mailbox = mailbox;
        this.users = users;
    }

    @Operation(summary = "Read in-memory emails",
            description = "Super admin, `dev` profile and no SMTP server only. Newest first.")
    @ApiResponse(responseCode = "200", description = "Messages", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "`MAILBOX_NOT_AVAILABLE`", content = @Content)
    @GetMapping("/api/v1/dev/mailbox")
    public List<Message> messages(@RequestParam String to) {
        boolean superAdmin = users.findById(CurrentUser.id()).map(u -> u.isSuperAdmin()).orElse(false);
        if (!superAdmin) {
            throw ApiException.forbidden();
        }
        NotificationConfig.InMemoryNotificationGateway box = mailbox.getIfAvailable();
        if (box == null) {
            throw ApiException.notFound("MAILBOX_NOT_AVAILABLE"); // SMTP is configured: use the mail catcher instead
        }
        return box.sent().stream().filter(m -> m.toEmail().equalsIgnoreCase(to.trim()))
                .map(m -> new Message(m.toEmail(), m.template().name(), m.locale(), m.params())).toList().reversed();
    }
}
