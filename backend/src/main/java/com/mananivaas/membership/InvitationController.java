package com.mananivaas.membership;

import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.identity.TokenService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@RestController
public class InvitationController {

    public record AcceptRequest(@NotBlank @Size(max = 200) String token, @Size(max = 128) String password) {
    }

    public record AcceptResponse(String accessToken, String tokenType, long expiresIn, UUID apartmentId) {
    }

    private final InvitationService invitations;
    private final TokenService tokens;

    public InvitationController(InvitationService invitations, TokenService tokens) {
        this.invitations = invitations;
        this.tokens = tokens;
    }

    @PostMapping("/api/v1/auth/invite/accept")
    public ResponseEntity<AcceptResponse> accept(@Valid @RequestBody AcceptRequest req, HttpServletRequest http) {
        InvitationService.AcceptResult r = invitations.accept(req.token(), req.password(), http.getRemoteAddr());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, tokens.refreshCookie(r.tokens()).toString())
                .body(new AcceptResponse(r.tokens().accessToken(), "Bearer", r.tokens().expiresInSeconds(), r.apartmentId()));
    }
}
