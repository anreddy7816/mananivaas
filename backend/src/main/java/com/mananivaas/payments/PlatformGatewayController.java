package com.mananivaas.payments;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.security.CurrentUser;
import com.mananivaas.identity.UserRepository;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Platform operator view of provider links (operational metadata only — no society finances, spec §2
 * SUPER_ADMIN) and the verification step that activates a real provider link.
 */
@Tag(name = "Platform")
@RestController
@RequestMapping("/api/v1/platform/gateway-accounts")
public class PlatformGatewayController {

    public record LinkView(UUID id, UUID apartmentId, String apartmentName, String provider, String merchantRef, String status,
                           Instant createdAt, Instant verifiedAt) {
    }

    private final GatewayAccountService gateways;
    private final UserRepository users;
    private final JdbcTemplate jdbc;

    private final com.mananivaas.identity.PlatformAdminGuard guard;

    public PlatformGatewayController(GatewayAccountService gateways, UserRepository users, JdbcTemplate jdbc,
                                     com.mananivaas.identity.PlatformAdminGuard guard) {
        this.guard = guard;
        this.gateways = gateways;
        this.users = users;
        this.jdbc = jdbc;
    }

    @Operation(summary = "List provider links of all societies",
            description = "Operational metadata only, no society finances. Pending verification first; at most 200.")
    @GetMapping
    public List<LinkView> list() {
        requireSuperAdmin();
        return jdbc.query("""
                SELECT g.id, g.apartment_id, a.name, g.provider, g.merchant_ref, g.status, g.created_at, g.verified_at
                FROM gateway_accounts g JOIN apartments a ON a.id = g.apartment_id
                ORDER BY (g.status = 'PENDING_VERIFICATION') DESC, g.created_at DESC LIMIT 200
                """, (rs, i) -> new LinkView(rs.getObject("id", UUID.class), rs.getObject("apartment_id", UUID.class), rs.getString("name"),
                rs.getString("provider"), rs.getString("merchant_ref"), rs.getString("status"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("verified_at") == null ? null : rs.getTimestamp("verified_at").toInstant()));
    }

    @Operation(summary = "Verify and activate a provider link")
    @PostMapping("/{apartmentId}/{id}/activate")
    public GatewayAccountService.GatewayAccountView activate(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                                             @Valid @RequestBody GatewayAccountService.ActivateRequest req) {
        return gateways.activate(apartmentId, id, req, requireSuperAdmin());
    }

    private UUID requireSuperAdmin() {
        return guard.requireSuperAdmin();
    }
}
