package com.mananivaas.identity;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.error.ApiException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Authentication")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    /** Custom header required on cookie-authenticated endpoints (CSRF defense, ADR-0004). */
    public static final String CSRF_HEADER = "X-Requested-With";
    public static final String CSRF_VALUE = "myapartment";

    public record LoginRequest(@NotBlank @Size(max = 254) String identifier, @NotBlank @Size(max = 128) String password) {
    }

    /** {@code mfaRequired}: no tokens yet; send {@code mfaToken} with a code to {@code /auth/mfa/verify}. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record TokenResponse(String accessToken, String tokenType, Long expiresIn, Boolean mfaRequired, String mfaToken) {
        static TokenResponse of(TokenService.IssuedTokens t) {
            return new TokenResponse(t.accessToken(), "Bearer", t.expiresInSeconds(), null, null);
        }

        static TokenResponse challenge(String mfaToken) {
            return new TokenResponse(null, null, null, true, mfaToken);
        }
    }

    public record ResetRequest(@NotBlank @Size(max = 254) String identifier) {
    }

    public record ResetConfirm(@NotBlank @Size(max = 200) String token, @NotBlank @Size(max = 128) String newPassword) {
    }

    private final AuthService auth;
    private final TokenService tokens;

    public AuthController(AuthService auth, TokenService tokens) {
        this.auth = auth;
        this.tokens = tokens;
    }

    @Operation(summary = "Log in",
            description = "Returns tokens and sets the refresh cookie, or `mfaRequired` with an `mfaToken` for `POST "
                    + "/api/v1/auth/mfa/verify`.")
    @SecurityRequirements
    @ApiResponse(responseCode = "200", description = "Signed in, or a second factor is required", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Login failed", content = @Content)
    @PostMapping("/login")
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        AuthService.LoginOutcome o = auth.login(req.identifier(), req.password(), http.getRemoteAddr());
        if (o.tokens() == null) {
            return ResponseEntity.ok(TokenResponse.challenge(o.mfaToken()));
        }
        return withCookie(o.tokens());
    }

    @Operation(summary = "Refresh the access token",
            description = "Uses and rotates the refresh cookie. On 401 the stale cookie is cleared.")
    @SecurityRequirements
    @ApiResponse(responseCode = "200", description = "New access token", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Refresh token missing, invalid or expired", content = @Content)
    @ApiResponse(responseCode = "403", description = "`CSRF_HEADER_MISSING`", content = @Content)
    @PostMapping("/refresh")
    public ResponseEntity<TokenResponse> refresh(
            @CookieValue(name = TokenService.REFRESH_COOKIE, required = false) String refreshToken,
            @RequestHeader(name = CSRF_HEADER, required = false) String csrf,
            HttpServletRequest http) {
        requireCsrfHeader(csrf);
        try {
            return withCookie(auth.refresh(refreshToken, http.getRemoteAddr()));
        } catch (ApiException e) {
            if (e.status() == HttpStatus.UNAUTHORIZED) {
                // Clear the stale cookie so the browser stops presenting it.
                throw new CookieClearingException(e, tokens.clearedCookie().toString());
            }
            throw e;
        }
    }

    @Operation(summary = "Log out",
            description = "Ends the session of the refresh cookie and clears the cookie.")
    @SecurityRequirements
    @ApiResponse(responseCode = "204", description = "Logged out", content = @Content)
    @ApiResponse(responseCode = "403", description = "`CSRF_HEADER_MISSING`", content = @Content)
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = TokenService.REFRESH_COOKIE, required = false) String refreshToken,
            @RequestHeader(name = CSRF_HEADER, required = false) String csrf) {
        requireCsrfHeader(csrf);
        auth.logout(refreshToken);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, tokens.clearedCookie().toString()).build();
    }

    @Operation(summary = "Request a password reset")
    @SecurityRequirements
    @ApiResponse(responseCode = "202", description = "Request accepted", content = @Content)
    @PostMapping("/password-reset/request")
    public ResponseEntity<Void> requestReset(@Valid @RequestBody ResetRequest req, HttpServletRequest http) {
        auth.requestPasswordReset(req.identifier(), http.getRemoteAddr());
        return ResponseEntity.accepted().build();
    }

    @Operation(summary = "Set a new password with a reset token")
    @SecurityRequirements
    @ApiResponse(responseCode = "204", description = "Password changed", content = @Content)
    @PostMapping("/password-reset/confirm")
    public ResponseEntity<Void> confirmReset(@Valid @RequestBody ResetConfirm req, HttpServletRequest http) {
        auth.confirmPasswordReset(req.token(), req.newPassword(), http.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    ResponseEntity<TokenResponse> withCookie(TokenService.IssuedTokens t) {
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, tokens.refreshCookie(t).toString()).body(TokenResponse.of(t));
    }

    static void requireCsrfHeader(String value) {
        if (!CSRF_VALUE.equals(value)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CSRF_HEADER_MISSING", "Missing required request header");
        }
    }

    /** Carries a Set-Cookie header alongside a 401 problem response. */
    public static class CookieClearingException extends ApiException {
        private final String setCookie;

        CookieClearingException(ApiException cause, String setCookie) {
            super(cause.status(), cause.code(), cause.getMessage());
            this.setCookie = setCookie;
        }

        public String setCookie() {
            return setCookie;
        }
    }
}
