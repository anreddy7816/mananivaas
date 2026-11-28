package com.mananivaas.identity;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.security.CurrentUser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Two-step verification (ADR-0012). Self-service routes act only on the caller; none are tenant-scoped. */
@RestController
public class MfaController {

    public record VerifyRequest(@NotBlank @Size(max = 200) String mfaToken, @Pattern(regexp = "^[0-9]{6}$") String code,
                                @Size(max = 20) String recoveryCode) {
    }

    public record PasswordRequest(@NotBlank @Size(max = 128) String password) {
    }

    public record CodeRequest(@NotBlank @Pattern(regexp = "^[0-9]{6}$") String code) {
    }

    public record DisableRequest(@NotBlank @Size(max = 128) String password, @NotBlank @Pattern(regexp = "^[0-9]{6}$") String code) {
    }

    public record EnableResponse(List<String> recoveryCodes, String accessToken, String tokenType, long expiresIn) {
    }

    public record ResetRequest(@NotBlank @Size(max = 254) String identifier) {
    }

    public record RecoveryCodesResponse(List<String> recoveryCodes) {
    }

    private final MfaService mfa;
    private final TokenService tokens;
    private final PlatformAdminGuard platform;
    private final AuthService auth;

    public MfaController(MfaService mfa, TokenService tokens, PlatformAdminGuard platform, AuthService auth) {
        this.auth = auth;
        this.mfa = mfa;
        this.tokens = tokens;
        this.platform = platform;
    }

    /** Second login step (public: authenticated by the single-use challenge token from {@code /auth/login}). */
    @PostMapping("/api/v1/auth/mfa/verify")
    public ResponseEntity<AuthController.TokenResponse> verify(@Valid @RequestBody VerifyRequest req, HttpServletRequest http) {
        TokenService.IssuedTokens t = mfa.verifyChallenge(req.mfaToken(), req.code(), req.recoveryCode(), http.getRemoteAddr());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, tokens.refreshCookie(t).toString())
                .body(AuthController.TokenResponse.of(t));
    }

    @GetMapping("/api/v1/me/mfa")
    public MfaService.Status status() {
        return mfa.status(CurrentUser.id());
    }

    @PostMapping("/api/v1/me/mfa/setup")
    public MfaService.Setup setup(@Valid @RequestBody PasswordRequest req) {
        return mfa.setup(CurrentUser.id(), req.password());
    }

    /** Confirms enrolment; replaces the session (refresh cookie) with one that counts as verified. */
    @PostMapping("/api/v1/me/mfa/enable")
    public ResponseEntity<EnableResponse> enable(@Valid @RequestBody CodeRequest req) {
        MfaService.Enabled e = mfa.enable(CurrentUser.id(), req.code());
        TokenService.IssuedTokens t = e.tokens();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, tokens.refreshCookie(t).toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new EnableResponse(e.recoveryCodes(), t.accessToken(), "Bearer", t.expiresInSeconds()));
    }

    @PostMapping("/api/v1/me/mfa/disable")
    public ResponseEntity<Void> disable(@Valid @RequestBody DisableRequest req) {
        mfa.disable(CurrentUser.id(), req.password(), req.code());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/me/mfa/recovery-codes")
    public ResponseEntity<RecoveryCodesResponse> regenerate(@Valid @RequestBody CodeRequest req) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new RecoveryCodesResponse(mfa.regenerateRecoveryCodes(CurrentUser.id(), req.code())));
    }

    /** Platform operator: reset a user's MFA after out-of-band identity verification (lost device and codes). */
    @PostMapping("/api/v1/platform/mfa-resets")
    public ResponseEntity<Void> platformReset(@Valid @RequestBody ResetRequest req) {
        UUID actor = platform.requireSuperAdmin();
        UUID target = auth.lookup(req.identifier()).map(User::getId)
                .orElseThrow(() -> com.mananivaas.common.error.ApiException.notFound("USER_NOT_FOUND"));
        mfa.platformReset(actor, target);
        return ResponseEntity.noContent().build();
    }
}
