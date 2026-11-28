package com.mananivaas.identity;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.AppProperties;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.security.RateLimiter;
import com.mananivaas.common.util.AfterCommit;
import com.mananivaas.common.util.Identifiers;
import com.mananivaas.common.util.Tokens;
import com.mananivaas.notifications.NotificationGateway;
import com.mananivaas.notifications.OutboundMessage;

@Service
public class AuthService {
    /** Pre-computed hash used to equalize timing when the user does not exist. */
    private final String dummyHash;

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordResetTokenRepository resetTokens;
    private final TokenService tokenService;
    private final PasswordEncoder passwordEncoder;
    private final RateLimiter rateLimiter;
    private final NotificationGateway notifications;
    private final AuditService audit;
    private final MfaService mfa;
    private final AppProperties props;
    private final Clock clock;

    public AuthService(UserRepository users, RefreshTokenRepository refreshTokens, PasswordResetTokenRepository resetTokens,
                       TokenService tokenService, PasswordEncoder passwordEncoder, RateLimiter rateLimiter,
                       NotificationGateway notifications, AuditService audit, MfaService mfa, AppProperties props, Clock clock) {
        this.mfa = mfa;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.resetTokens = resetTokens;
        this.tokenService = tokenService;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.notifications = notifications;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("dummy-password-for-timing");
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_INVALID_CREDENTIALS", "Invalid login details");
    }

    private static ApiException invalidSession() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_SESSION_INVALID", "Session expired; please sign in again");
    }

    public Optional<User> lookup(String identifier) {
        if (identifier == null) {
            return Optional.empty();
        }
        if (Identifiers.looksLikeEmail(identifier)) {
            return Identifiers.normalizeEmail(identifier).flatMap(users::findByEmail);
        }
        return Identifiers.normalizeMobile(identifier).flatMap(users::findByMobile);
    }

    /** Either tokens (no second factor configured) or a challenge token for the second step. */
    public record LoginOutcome(TokenService.IssuedTokens tokens, String mfaToken) {
    }

    @Transactional
    public LoginOutcome login(String identifier, String password, String clientIp) {
        rateLimiter.check("login-ip:" + clientIp);
        rateLimiter.check("login-id:" + String.valueOf(identifier).trim().toLowerCase());
        Optional<User> user = lookup(identifier);
        String hash = user.map(User::getPasswordHash).orElse(null);
        boolean matches = passwordEncoder.matches(password == null ? "" : password, hash == null ? dummyHash : hash);
        if (user.isEmpty() || hash == null || !matches || user.get().getStatus() != User.Status.ACTIVE) {
            throw invalidCredentials();
        }
        if (user.get().isMfaEnabled()) {
            return new LoginOutcome(null, mfa.startChallenge(user.get()));
        }
        return new LoginOutcome(tokenService.issue(user.get().getId(), UUID.randomUUID()), null);
    }

    /** Rotates the refresh token. Reuse of an already-rotated token revokes the whole family. */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenService.IssuedTokens refresh(String rawToken, String clientIp) {
        rateLimiter.check("refresh-ip:" + clientIp);
        if (rawToken == null || rawToken.isBlank()) {
            throw invalidSession();
        }
        Instant now = clock.instant();
        RefreshToken token = refreshTokens.findByTokenHash(Tokens.sha256(rawToken)).orElseThrow(AuthService::invalidSession);
        if (token.wasAlreadyUsed()) {
            refreshTokens.revokeFamily(token.getFamilyId(), now);
            throw invalidSession();
        }
        if (!token.isUsable(now)) {
            throw invalidSession();
        }
        User user = users.findById(token.getUserId()).orElseThrow(AuthService::invalidSession);
        if (user.getStatus() != User.Status.ACTIVE) {
            refreshTokens.revokeFamily(token.getFamilyId(), now);
            throw invalidSession();
        }
        token.markRotated(now);
        return tokenService.issue(user.getId(), token.getFamilyId(), token.isMfa());
    }

    @Transactional
    public void logout(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        refreshTokens.findByTokenHash(Tokens.sha256(rawToken))
                .ifPresent(t -> refreshTokens.revokeFamily(t.getFamilyId(), clock.instant()));
    }

    /** Always succeeds from the caller's perspective, to avoid account enumeration. */
    @Transactional
    public void requestPasswordReset(String identifier, String clientIp) {
        rateLimiter.check("reset-ip:" + clientIp);
        rateLimiter.check("reset-id:" + String.valueOf(identifier).trim().toLowerCase());
        Optional<User> found = lookup(identifier);
        if (found.isEmpty() || found.get().getStatus() == User.Status.DISABLED || found.get().getEmail() == null) {
            return; // mobile-only users need the OTP/SMS adapter (P1)
        }
        User user = found.get();
        Instant now = clock.instant();
        resetTokens.invalidateOutstanding(user.getId(), now);
        String raw = Tokens.newToken();
        resetTokens.save(new PasswordResetToken(user.getId(), Tokens.sha256(raw), now.plus(props.security().passwordResetTtl())));
        audit.recordAs(user.getId(), null, "PASSWORD_RESET_REQUESTED", "USER", user.getId(), Map.of());
        String link = props.web().publicBaseUrl() + "/reset-password#token=" + raw;
        OutboundMessage msg = new OutboundMessage(user.getEmail(), OutboundMessage.TemplateKey.PASSWORD_RESET, user.getLocale(),
                Map.of("link", link, "expiresMinutes", String.valueOf(props.security().passwordResetTtl().toMinutes())));
        AfterCommit.run(() -> notifications.send(msg));
    }

    @Transactional
    public void confirmPasswordReset(String rawToken, String newPassword, String clientIp) {
        rateLimiter.check("reset-confirm-ip:" + clientIp);
        PasswordPolicy.check(newPassword, "newPassword");
        Instant now = clock.instant();
        PasswordResetToken token = rawToken == null ? null : resetTokens.findByTokenHash(Tokens.sha256(rawToken)).orElse(null);
        if (token == null || !token.isUsable(now)) {
            throw ApiException.unprocessable("TOKEN_INVALID", "This link is invalid or has expired");
        }
        User user = users.findById(token.getUserId()).orElseThrow();
        if (user.getStatus() == User.Status.DISABLED) {
            throw ApiException.unprocessable("TOKEN_INVALID", "This link is invalid or has expired");
        }
        token.consume(now);
        user.activateWithPassword(passwordEncoder.encode(newPassword));
        refreshTokens.revokeAllForUser(user.getId(), now);
        audit.recordAs(user.getId(), null, "PASSWORD_RESET_COMPLETED", "USER", user.getId(), Map.of());
    }
}
