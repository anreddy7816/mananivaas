package com.mananivaas.membership;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.AppProperties;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.security.RateLimiter;
import com.mananivaas.common.util.AfterCommit;
import com.mananivaas.common.util.Tokens;
import com.mananivaas.identity.PasswordPolicy;
import com.mananivaas.identity.TokenService;
import com.mananivaas.identity.User;
import com.mananivaas.identity.UserRepository;
import com.mananivaas.notifications.NotificationGateway;
import com.mananivaas.notifications.OutboundMessage;
import com.mananivaas.tenancy.Apartment;

/**
 * Invitations prove identity: a membership becomes ACTIVE only when someone presents the single-use
 * token delivered to the invitee's own email (spec §2 "verify identity before granting access").
 */
@Service
public class InvitationService {

    private final InvitationRepository invitations;
    private final MembershipRepository memberships;
    private final UserRepository users;
    private final NotificationGateway notifications;
    private final TokenService tokenService;
    private final PasswordEncoder passwordEncoder;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final AppProperties props;
    private final Clock clock;
    private final TransactionTemplate newTx;

    public InvitationService(InvitationRepository invitations, MembershipRepository memberships, UserRepository users,
                             NotificationGateway notifications, TokenService tokenService, PasswordEncoder passwordEncoder,
                             RateLimiter rateLimiter, AuditService audit, AppProperties props, Clock clock,
                             PlatformTransactionManager txManager) {
        this.invitations = invitations;
        this.memberships = memberships;
        this.users = users;
        this.notifications = notifications;
        this.tokenService = tokenService;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
        this.newTx = new TransactionTemplate(txManager);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Creates a fresh invitation (expiring older ones) and emails it after commit. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Invitation issue(Apartment apartment, Membership membership, User user, UUID actorId) {
        Instant now = clock.instant();
        invitations.findByApartmentIdAndMembershipIdOrderByCreatedAtDesc(apartment.getId(), membership.getId())
                .forEach(i -> i.expire(now));
        String raw = Tokens.newToken();
        Invitation.Channel channel = user.getEmail() != null ? Invitation.Channel.EMAIL : Invitation.Channel.MOBILE;
        Invitation inv = new Invitation(apartment.getId(), membership.getId(), user.getId(), Tokens.sha256(raw), channel,
                now.plus(props.security().invitationTtl()), actorId);
        if (channel == Invitation.Channel.MOBILE) {
            inv.setDeliveryStatus(Invitation.DeliveryStatus.NO_PROVIDER); // SMS/WhatsApp provider is P1
        }
        invitations.save(inv);
        audit.recordAs(actorId, apartment.getId(), "INVITATION_ISSUED", "MEMBERSHIP", membership.getId(),
                Map.of("role", membership.getRole().name(), "channel", channel.name()));
        if (channel == Invitation.Channel.EMAIL) {
            String link = props.web().publicBaseUrl() + "/invite#token=" + raw;
            OutboundMessage msg = new OutboundMessage(user.getEmail(), OutboundMessage.TemplateKey.INVITATION,
                    apartment.getDefaultLocale(), Map.of(
                    "name", user.getFullName(), "apartmentName", apartment.getName(), "link", link,
                    "expiresHours", String.valueOf(props.security().invitationTtl().toHours())));
            UUID invId = inv.getId();
            UUID aptId = apartment.getId();
            AfterCommit.run(() -> {
                boolean ok = notifications.send(msg);
                newTx.executeWithoutResult(s -> invitations.findByApartmentIdAndId(aptId, invId).ifPresent(i ->
                        i.setDeliveryStatus(ok ? Invitation.DeliveryStatus.SENT : Invitation.DeliveryStatus.FAILED)));
            });
        }
        return inv;
    }

    public record AcceptResult(TokenService.IssuedTokens tokens, UUID apartmentId) {
    }

    @Transactional
    public AcceptResult accept(String rawToken, String password, String clientIp) {
        rateLimiter.check("invite-ip:" + clientIp);
        Instant now = clock.instant();
        Invitation inv = rawToken == null ? null : invitations.findByTokenHash(Tokens.sha256(rawToken)).orElse(null);
        if (inv == null || !inv.isUsable(now)) {
            throw ApiException.unprocessable("TOKEN_INVALID", "This invitation is invalid or has expired");
        }
        User user = users.findById(inv.getUserId()).orElseThrow();
        Membership membership = memberships.findByApartmentIdAndId(inv.getApartmentId(), inv.getMembershipId()).orElseThrow();
        if (user.getStatus() == User.Status.DISABLED || membership.getStatus() == Membership.Status.REVOKED) {
            throw ApiException.unprocessable("TOKEN_INVALID", "This invitation is invalid or has expired");
        }
        if (user.getPasswordHash() == null) {
            PasswordPolicy.check(password, "password");
            user.activateWithPassword(passwordEncoder.encode(password));
        } else {
            user.activate(); // existing account: the emailed token already proves control of the address
        }
        inv.consume(now);
        membership.setStatus(Membership.Status.ACTIVE);
        audit.recordAs(user.getId(), inv.getApartmentId(), "INVITATION_ACCEPTED", "MEMBERSHIP", membership.getId(),
                Map.of("role", membership.getRole().name()));
        return new AcceptResult(tokenService.issue(user.getId(), UUID.randomUUID()), inv.getApartmentId());
    }
}
