package com.mananivaas.identity;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.security.RateLimiter;
import com.mananivaas.common.util.Tokens;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/**
 * TOTP two-step verification (ADR-0012): enrolment with confirmation, login challenge, one-time recovery codes,
 * replay protection per time step, platform reset for lost devices. Every state change is audited.
 */
@Service
public class MfaService {
    static final int RECOVERY_CODES = 10;
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // no 0/O, 1/I
    private static final SecureRandom RANDOM = new SecureRandom();

    public record Status(boolean enabled, Instant enabledAt, boolean required, boolean satisfied, long recoveryCodesRemaining) {
    }

    public record Setup(String secret, String otpauthUri) {
    }

    public record Enabled(List<String> recoveryCodes, TokenService.IssuedTokens tokens) {
    }

    private final UserRepository users;
    private final MfaChallengeRepository challenges;
    private final MfaRecoveryCodeRepository recoveryCodes;
    private final RefreshTokenRepository refreshTokens;
    private final TokenService tokenService;
    private final PasswordEncoder passwordEncoder;
    private final SecretBox box;
    private final MfaPolicy policy;
    private final MfaProperties props;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final EntityManager em;
    private final Clock clock;

    public MfaService(UserRepository users, MfaChallengeRepository challenges, MfaRecoveryCodeRepository recoveryCodes,
                      RefreshTokenRepository refreshTokens, TokenService tokenService, PasswordEncoder passwordEncoder,
                      SecretBox box, MfaPolicy policy, MfaProperties props, RateLimiter rateLimiter, AuditService audit,
                      EntityManager em, Clock clock) {
        this.users = users;
        this.challenges = challenges;
        this.recoveryCodes = recoveryCodes;
        this.refreshTokens = refreshTokens;
        this.tokenService = tokenService;
        this.passwordEncoder = passwordEncoder;
        this.box = box;
        this.policy = policy;
        this.props = props;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.em = em;
        this.clock = clock;
    }

    private static ApiException challengeInvalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "MFA_CHALLENGE_INVALID", "Sign-in step expired; please sign in again");
    }

    private static ApiException codeInvalid(HttpStatus status) {
        return new ApiException(status, "MFA_CODE_INVALID", "The code is not valid");
    }

    private User lockUser(UUID userId) {
        User u = em.find(User.class, userId, LockModeType.PESSIMISTIC_WRITE);
        if (u == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required");
        }
        return u;
    }

    private void requirePassword(User user, String password) {
        rateLimiter.check("mfa-password:" + user.getId());
        if (password == null || user.getPasswordHash() == null || !passwordEncoder.matches(password, user.getPasswordHash())) {
            throw ApiException.unprocessable("PASSWORD_INCORRECT", "The password is not correct");
        }
    }

    /** Called by login after a correct password for a user with MFA on. Returns the raw challenge token. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public String startChallenge(User user) {
        String raw = Tokens.newToken();
        challenges.save(new MfaChallenge(user.getId(), Tokens.sha256(raw), clock.instant().plus(props.challengeTtl())));
        return raw;
    }

    /** Second login step: a current TOTP code or an unused recovery code. */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenService.IssuedTokens verifyChallenge(String rawToken, String code, String recoveryCode, String clientIp) {
        rateLimiter.check("mfa-verify-ip:" + clientIp);
        Instant now = clock.instant();
        MfaChallenge ch = rawToken == null || rawToken.isBlank() ? null
                : challenges.findByTokenHash(Tokens.sha256(rawToken)).orElse(null);
        if (ch == null || !ch.isUsable(now)) {
            throw challengeInvalid();
        }
        User user = lockUser(ch.getUserId());
        if (user.getStatus() != User.Status.ACTIVE || !user.isMfaEnabled()) {
            ch.consume(now);
            throw challengeInvalid();
        }
        boolean ok;
        boolean usedRecovery = false;
        if (recoveryCode != null && !recoveryCode.isBlank()) {
            ok = useRecoveryCode(user, recoveryCode, now);
            usedRecovery = ok;
        } else {
            ok = checkTotp(user, user.getMfaSecretEnc(), code, now);
        }
        if (!ok) {
            ch.fail(now, props.maxAttempts());
            throw codeInvalid(HttpStatus.UNAUTHORIZED);
        }
        ch.consume(now);
        if (usedRecovery) {
            audit.recordAs(user.getId(), null, "MFA_RECOVERY_CODE_USED", "USER", user.getId(),
                    Map.of("remaining", recoveryCodes.countByUserIdAndUsedAtIsNull(user.getId())));
        }
        return tokenService.issue(user.getId(), UUID.randomUUID(), true);
    }

    private boolean checkTotp(User user, String sealedSecret, String code, Instant now) {
        if (sealedSecret == null) {
            return false;
        }
        long step = Totp.match(box.open(sealedSecret), code == null ? null : code.trim(), now.getEpochSecond());
        return step >= 0 && user.useMfaStep(step);
    }

    private boolean useRecoveryCode(User user, String code, Instant now) {
        return recoveryCodes.findByUserIdAndCodeHashAndUsedAtIsNull(user.getId(), Tokens.sha256(normalize(code)))
                .map(c -> {
                    c.use(now);
                    return true;
                }).orElse(false);
    }

    static String normalize(String code) {
        return code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    private List<String> newRecoveryCodes(UUID userId) {
        recoveryCodes.deleteAllForUser(userId);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODES; i++) {
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < 10; j++) {
                sb.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
            }
            String code = sb.substring(0, 5) + "-" + sb.substring(5);
            recoveryCodes.save(new MfaRecoveryCode(userId, Tokens.sha256(normalize(code))));
            out.add(code);
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Status status(UUID userId) {
        User u = users.findById(userId).orElseThrow();
        return new Status(u.isMfaEnabled(), u.getMfaEnabledAt(), policy.requiredFor(userId), MfaPolicy.sessionHasSecondFactor(),
                u.isMfaEnabled() ? recoveryCodes.countByUserIdAndUsedAtIsNull(userId) : 0);
    }

    /** Step 1 of enrolment: re-authenticate with the password, get a new secret to add to an authenticator app. */
    @Transactional
    public Setup setup(UUID userId, String password) {
        User user = lockUser(userId);
        requirePassword(user, password);
        if (user.isMfaEnabled()) {
            throw ApiException.conflict("MFA_ALREADY_ENABLED", "Two-step verification is already on");
        }
        String secret = Totp.newSecret();
        user.startMfaEnrolment(box.seal(secret));
        String account = user.getEmail() != null ? user.getEmail() : user.getMobile();
        return new Setup(secret, Totp.otpauthUri(props.issuer(), account == null ? user.getId().toString() : account, secret));
    }

    /**
     * Step 2: confirm with a code from the app. Turns MFA on, returns recovery codes (shown once), ends every other
     * session and issues a fresh session that counts as verified.
     */
    @Transactional
    public Enabled enable(UUID userId, String code) {
        User user = lockUser(userId);
        if (user.isMfaEnabled()) {
            throw ApiException.conflict("MFA_ALREADY_ENABLED", "Two-step verification is already on");
        }
        if (user.getMfaPendingEnc() == null) {
            throw ApiException.unprocessable("MFA_SETUP_NOT_STARTED", "Start the set-up first");
        }
        rateLimiter.check("mfa-enable:" + userId);
        Instant now = clock.instant();
        long step = Totp.match(box.open(user.getMfaPendingEnc()), code == null ? null : code.trim(), now.getEpochSecond());
        if (step < 0) {
            throw codeInvalid(HttpStatus.UNPROCESSABLE_ENTITY);
        }
        user.confirmMfa(now, step);
        List<String> codes = newRecoveryCodes(userId);
        refreshTokens.revokeAllForUser(userId, now);
        audit.recordAs(userId, null, "MFA_ENABLED", "USER", userId, Map.of());
        return new Enabled(codes, tokenService.issue(userId, UUID.randomUUID(), true));
    }

    /** Turn MFA off (password + current code). Refused while the user's role requires it. */
    @Transactional
    public void disable(UUID userId, String password, String code) {
        User user = lockUser(userId);
        requirePassword(user, password);
        if (!user.isMfaEnabled()) {
            return;
        }
        if (policy.requiredFor(userId)) {
            throw ApiException.unprocessable("MFA_REQUIRED_FOR_ROLE", "Your role requires two-step verification");
        }
        if (!checkTotp(user, user.getMfaSecretEnc(), code, clock.instant())) {
            throw codeInvalid(HttpStatus.UNPROCESSABLE_ENTITY);
        }
        user.disableMfa();
        recoveryCodes.deleteAllForUser(userId);
        audit.recordAs(userId, null, "MFA_DISABLED", "USER", userId, Map.of());
    }

    /** New set of recovery codes (the old ones stop working). Needs a current code. */
    @Transactional
    public List<String> regenerateRecoveryCodes(UUID userId, String code) {
        User user = lockUser(userId);
        if (!user.isMfaEnabled()) {
            throw ApiException.unprocessable("MFA_NOT_ENABLED", "Two-step verification is off");
        }
        rateLimiter.check("mfa-regenerate:" + userId);
        if (!checkTotp(user, user.getMfaSecretEnc(), code, clock.instant())) {
            throw codeInvalid(HttpStatus.UNPROCESSABLE_ENTITY);
        }
        List<String> codes = newRecoveryCodes(userId);
        audit.recordAs(userId, null, "MFA_RECOVERY_CODES_REGENERATED", "USER", userId, Map.of());
        return codes;
    }

    /**
     * Platform operator resets MFA for a user who lost their device and recovery codes (after verifying identity out of
     * band). Signs the user out everywhere; a privileged user must enrol again at next sign-in.
     */
    @Transactional
    public void platformReset(UUID actorId, UUID targetUserId) {
        if (actorId.equals(targetUserId)) {
            throw ApiException.unprocessable("MFA_RESET_SELF", "Use your own security settings");
        }
        User user = users.findById(targetUserId).orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND"));
        user = lockUser(user.getId());
        user.disableMfa();
        recoveryCodes.deleteAllForUser(targetUserId);
        refreshTokens.revokeAllForUser(targetUserId, clock.instant());
        audit.recordAs(actorId, null, "MFA_RESET_BY_PLATFORM", "USER", targetUserId, Map.of());
    }
}
