package com.mananivaas.identity;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.common.AppProperties;
import com.mananivaas.common.util.Tokens;

/** Issues access JWTs and rotating refresh tokens (ADR-0004). */
@Service
public class TokenService {
    public static final String REFRESH_COOKIE = "ma_refresh";
    public static final String REFRESH_COOKIE_PATH = "/api/v1/auth";

    public record IssuedTokens(String accessToken, long expiresInSeconds, String refreshToken, Instant refreshExpiresAt) {
    }

    private final JwtEncoder encoder;
    private final RefreshTokenRepository refreshTokens;
    private final AppProperties props;
    private final Clock clock;

    public TokenService(JwtEncoder encoder, RefreshTokenRepository refreshTokens, AppProperties props, Clock clock) {
        this.encoder = encoder;
        this.refreshTokens = refreshTokens;
        this.props = props;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public IssuedTokens issue(UUID userId, UUID familyId) {
        Instant now = clock.instant();
        Instant accessExp = now.plus(props.security().accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(props.security().jwtIssuer())
                .audience(java.util.List.of(props.security().jwtAudience()))
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(accessExp)
                .id(UUID.randomUUID().toString())
                .build();
        String access = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();

        String refresh = Tokens.newToken();
        Instant refreshExp = now.plus(props.security().refreshTokenTtl());
        refreshTokens.save(new RefreshToken(userId, familyId, Tokens.sha256(refresh), refreshExp));
        return new IssuedTokens(access, props.security().accessTokenTtl().toSeconds(), refresh, refreshExp);
    }

    public ResponseCookie refreshCookie(IssuedTokens tokens) {
        return ResponseCookie.from(REFRESH_COOKIE, tokens.refreshToken())
                .httpOnly(true)
                .secure(props.security().secureCookies())
                .sameSite("Strict")
                .path(REFRESH_COOKIE_PATH)
                .maxAge(props.security().refreshTokenTtl())
                .build();
    }

    public ResponseCookie clearedCookie() {
        return ResponseCookie.from(REFRESH_COOKIE, "")
                .httpOnly(true)
                .secure(props.security().secureCookies())
                .sameSite("Strict")
                .path(REFRESH_COOKIE_PATH)
                .maxAge(0)
                .build();
    }
}
