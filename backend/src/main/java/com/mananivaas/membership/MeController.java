package com.mananivaas.membership;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.security.CurrentUser;
import com.mananivaas.identity.User;
import com.mananivaas.identity.UserRepository;
import com.mananivaas.tenancy.Apartment;
import com.mananivaas.tenancy.ApartmentRepository;
import com.mananivaas.tenancy.FlatLabels;
import com.mananivaas.tenancy.FlatRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "My account")
@RestController
@RequestMapping("/api/v1/me")
public class MeController {

    public record FlatRef(UUID flatId, String label) {
    }

    public record MembershipView(UUID apartmentId, String apartmentName, String apartmentCode, Apartment.Status apartmentStatus,
                                 List<Role> roles, List<FlatRef> flats) {
    }

    public record MeResponse(UUID id, String fullName, String email, String mobile, String locale, boolean superAdmin,
                             List<MembershipView> memberships, boolean remindersOptOut,
                             /** Two-step verification; {@code required && !satisfied}: enrol or verify before admin work. */
                             com.mananivaas.identity.MfaService.Status mfa) {
    }

    /** Both fields optional; only the ones sent are changed. */
    public record PreferencesRequest(@Pattern(regexp = "en-IN|te-IN") String locale, Boolean remindersOptOut) {
    }

    private final UserRepository users;
    private final MembershipRepository memberships;
    private final ApartmentRepository apartments;
    private final FlatRepository flats;
    private final FlatLabels flatLabels;
    private final Clock clock;
    private final com.mananivaas.identity.MfaService mfa;

    public MeController(UserRepository users, MembershipRepository memberships, ApartmentRepository apartments,
                        FlatRepository flats, FlatLabels flatLabels, Clock clock,
                        com.mananivaas.identity.MfaService mfa) {
        this.mfa = mfa;
        this.users = users;
        this.memberships = memberships;
        this.apartments = apartments;
        this.flats = flats;
        this.flatLabels = flatLabels;
        this.clock = clock;
    }

    @Operation(summary = "Get my profile and societies")
    @GetMapping
    @Transactional(readOnly = true)
    public MeResponse me() {
        User user = currentUser();
        LocalDate today = LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
        Map<UUID, List<Membership>> byApartment = memberships.findByUserIdAndStatus(user.getId(), Membership.Status.ACTIVE)
                .stream().collect(Collectors.groupingBy(Membership::getApartmentId));
        List<MembershipView> views = byApartment.entrySet().stream().map(e -> {
            Apartment a = apartments.findById(e.getKey()).orElseThrow();
            List<UUID> ids = e.getValue().stream().map(Membership::getId).toList();
            var assigned = flats.findAssigned(a.getId(), ids, today);
            Map<UUID, String> labels = flatLabels.labels(a.getId(), assigned.stream().map(f -> f.getId()).toList());
            List<FlatRef> refs = assigned.stream().map(f -> new FlatRef(f.getId(), labels.get(f.getId())))
                    .sorted(Comparator.comparing(FlatRef::label)).toList();
            List<Role> roles = e.getValue().stream().map(Membership::getRole).sorted().toList();
            return new MembershipView(a.getId(), a.getName(), a.getCode(), a.getStatus(), roles, refs);
        }).sorted(Comparator.comparing(MembershipView::apartmentName)).toList();
        return new MeResponse(user.getId(), user.getFullName(), user.getEmail(), user.getMobile(), user.getLocale(),
                user.isSuperAdmin(), views, user.isRemindersOptOut(), mfa.status(user.getId()));
    }

    @Operation(summary = "Update my preferences",
            description = "Only the fields sent are changed.")
    @PatchMapping("/preferences")
    @Transactional
    public MeResponse preferences(@Valid @RequestBody PreferencesRequest req) {
        User user = currentUser();
        if (req.locale() != null) {
            user.setLocale(req.locale());
        }
        if (req.remindersOptOut() != null) {
            user.setRemindersOptOut(req.remindersOptOut());
        }
        return me();
    }

    private User currentUser() {
        return users.findById(CurrentUser.id())
                .filter(u -> u.getStatus() == User.Status.ACTIVE)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required"));
    }
}
