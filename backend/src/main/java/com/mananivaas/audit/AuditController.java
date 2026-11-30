package com.mananivaas.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Audit")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}/audit-events")
public class AuditController {

    public record AuditEventResponse(UUID id, UUID actorUserId, String actorName, String action, String entityType,
                                     UUID entityId, JsonNode changes, Instant occurredAt, String correlationId) {
    }

    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final ObjectMapper objectMapper;

    public AuditController(JdbcTemplate jdbc, TenantAccess access, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.access = access;
        this.objectMapper = objectMapper;
    }

    @Operation(summary = "List audit events",
            description = "Newest first.")
    @ApiPermission(Permission.AUDIT_READ)
    @GetMapping
    public PageResponse<AuditEventResponse> list(@PathVariable UUID apartmentId,
                                                 @RequestParam(required = false) Integer page,
                                                 @RequestParam(required = false) Integer size) {
        access.require(apartmentId, Permission.AUDIT_READ);
        var pageable = Paging.of(page, size, null, java.util.Map.of(), org.springframework.data.domain.Sort.unsorted());
        Long total = jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE apartment_id = ?", Long.class, apartmentId);
        List<AuditEventResponse> items = jdbc.query("""
                        SELECT a.id, a.actor_user_id, u.full_name, a.action, a.entity_type, a.entity_id, a.changes::text AS changes,
                               a.occurred_at, a.correlation_id
                        FROM audit_events a LEFT JOIN users u ON u.id = a.actor_user_id
                        WHERE a.apartment_id = ?
                        ORDER BY a.occurred_at DESC, a.id
                        LIMIT ? OFFSET ?
                        """,
                (rs, i) -> new AuditEventResponse(
                        rs.getObject("id", UUID.class), rs.getObject("actor_user_id", UUID.class), rs.getString("full_name"),
                        rs.getString("action"), rs.getString("entity_type"), rs.getObject("entity_id", UUID.class),
                        parse(rs.getString("changes")), rs.getTimestamp("occurred_at").toInstant(), rs.getString("correlation_id")),
                apartmentId, pageable.getPageSize(), pageable.getOffset());
        long t = total == null ? 0 : total;
        return new PageResponse<>(items, pageable.getPageNumber(), pageable.getPageSize(), t,
                (int) Math.ceil((double) t / pageable.getPageSize()));
    }

    private JsonNode parse(String json) {
        try {
            return json == null ? null : objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }
}
