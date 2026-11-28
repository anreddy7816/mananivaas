package com.mananivaas.tenancy;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.security.CurrentUser;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.identity.User;
import com.mananivaas.identity.UserDirectory;
import com.mananivaas.identity.UserRepository;
import com.mananivaas.membership.InvitationService;
import com.mananivaas.membership.Membership;
import com.mananivaas.membership.MembershipRepository;
import com.mananivaas.membership.Role;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Platform operations for SUPER_ADMIN. Exposes operational metadata only (name, code, status, flat
 * count) — never resident or financial data (spec §2).
 */
@Service
public class PlatformService {
    private static final Map<String, String> SORT = Map.of("name", "name", "code", "code", "createdAt", "createdAt");

    public record CreateApartmentRequest(
            @NotBlank @Size(min = 2, max = 200) String name,
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9-]{2,40}$") String code,
            @Size(max = 500) String address,
            @Pattern(regexp = "en-IN|te-IN") String defaultLocale,
            @NotBlank @Size(max = 200) String adminFullName,
            @Size(max = 254) String adminEmail,
            @Size(max = 20) String adminMobile) {
    }

    public record StatusRequest(@NotNull Apartment.Status status, @NotBlank @Size(max = 500) String reason) {
    }

    public record PlatformApartmentResponse(UUID id, String name, String code, Apartment.Status status, String defaultLocale,
                                            Instant createdAt, long flatCount) {
    }

    private final ApartmentRepository apartments;
    private final UserRepository users;
    private final UserDirectory directory;
    private final MembershipRepository memberships;
    private final InvitationService invitations;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final com.mananivaas.expenses.ExpenseSetupService expenseSetup;

    private final com.mananivaas.identity.PlatformAdminGuard guard;

    public PlatformService(ApartmentRepository apartments, UserRepository users, UserDirectory directory,
                           MembershipRepository memberships, InvitationService invitations, AuditService audit, JdbcTemplate jdbc,
                           com.mananivaas.expenses.ExpenseSetupService expenseSetup, com.mananivaas.identity.PlatformAdminGuard guard) {
        this.guard = guard;
        this.expenseSetup = expenseSetup;
        this.apartments = apartments;
        this.users = users;
        this.directory = directory;
        this.memberships = memberships;
        this.invitations = invitations;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    private UUID requireSuperAdmin() {
        return guard.requireSuperAdmin();
    }

    @Transactional(readOnly = true)
    public PageResponse<PlatformApartmentResponse> list(Integer page, Integer size, String sort) {
        requireSuperAdmin();
        var pageable = Paging.of(page, size, sort, SORT, Sort.by("name"));
        return PageResponse.of(apartments.findAll(pageable), this::toResponse);
    }

    @Transactional
    public PlatformApartmentResponse create(CreateApartmentRequest req) {
        UUID actor = requireSuperAdmin();
        String code = req.code().trim().toUpperCase(Locale.ROOT);
        if (apartments.existsByCode(code)) {
            throw ApiException.conflict("APARTMENT_CODE_EXISTS", "A society with this code already exists");
        }
        UserDirectory.Identity identity = UserDirectory.normalize(req.adminEmail(), req.adminMobile());
        Apartment a = apartments.save(new Apartment(req.name().trim(), code, req.address(), req.defaultLocale(), actor));
        User admin = directory.findOrCreate(req.adminFullName(), identity, a.getDefaultLocale());
        Membership m = memberships.save(new Membership(a.getId(), admin.getId(), Role.APARTMENT_ADMIN, actor));
        expenseSetup.createDefaultCategories(a.getId(), actor);
        audit.recordAs(actor, a.getId(), "APARTMENT_CREATED", "APARTMENT", a.getId(), Map.of("code", code, "name", a.getName()));
        audit.recordAs(actor, a.getId(), "MEMBERSHIP_CREATED", "MEMBERSHIP", m.getId(), Map.of("role", Role.APARTMENT_ADMIN.name()));
        invitations.issue(a, m, admin, actor);
        return toResponse(a);
    }

    @Transactional
    public PlatformApartmentResponse changeStatus(UUID apartmentId, StatusRequest req) {
        UUID actor = requireSuperAdmin();
        Apartment a = apartments.findById(apartmentId).orElseThrow(() -> ApiException.notFound("TENANT_NOT_FOUND"));
        if (a.getStatus() != req.status()) {
            Apartment.Status from = a.getStatus();
            a.setStatus(req.status());
            audit.recordAs(actor, a.getId(), "APARTMENT_STATUS_CHANGED", "APARTMENT", a.getId(),
                    Map.of("from", from.name(), "to", req.status().name(), "reason", req.reason()));
            apartments.saveAndFlush(a);
        }
        return toResponse(a);
    }

    private PlatformApartmentResponse toResponse(Apartment a) {
        Long flats = jdbc.queryForObject("SELECT count(*) FROM flats WHERE apartment_id = ?", Long.class, a.getId());
        return new PlatformApartmentResponse(a.getId(), a.getName(), a.getCode(), a.getStatus(), a.getDefaultLocale(),
                a.getCreatedAt(), flats == null ? 0 : flats);
    }
}
