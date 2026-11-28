package com.mananivaas.membership;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.identity.User;
import com.mananivaas.identity.UserDirectory;
import com.mananivaas.identity.UserRepository;
import com.mananivaas.membership.MemberDtos.AssignmentResponse;
import com.mananivaas.membership.MemberDtos.CreateMemberRequest;
import com.mananivaas.membership.MemberDtos.FlatAssignmentRequest;
import com.mananivaas.membership.MemberDtos.InvitationSummary;
import com.mananivaas.membership.MemberDtos.MemberResponse;
import com.mananivaas.tenancy.Apartment;
import com.mananivaas.tenancy.ApartmentRepository;
import com.mananivaas.tenancy.FlatLabels;
import com.mananivaas.tenancy.FlatRepository;

@Service
public class MemberService {
    private static final Map<String, String> SORT = Map.of("createdAt", "createdAt", "role", "role", "status", "status");

    private final MembershipRepository memberships;
    private final FlatMemberRepository flatMembers;
    private final InvitationRepository invitationRepo;
    private final InvitationService invitations;
    private final UserRepository users;
    private final UserDirectory directory;
    private final ApartmentRepository apartments;
    private final FlatRepository flats;
    private final FlatLabels flatLabels;
    private final TenantAccess access;
    private final AuditService audit;
    private final Clock clock;

    public MemberService(MembershipRepository memberships, FlatMemberRepository flatMembers, InvitationRepository invitationRepo,
                         InvitationService invitations, UserRepository users, UserDirectory directory,
                         ApartmentRepository apartments, FlatRepository flats, FlatLabels flatLabels,
                         TenantAccess access, AuditService audit, Clock clock) {
        this.memberships = memberships;
        this.flatMembers = flatMembers;
        this.invitationRepo = invitationRepo;
        this.invitations = invitations;
        this.users = users;
        this.directory = directory;
        this.apartments = apartments;
        this.flats = flats;
        this.flatLabels = flatLabels;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
    }

    @Transactional(readOnly = true)
    public PageResponse<MemberResponse> list(UUID apartmentId, Role role, Membership.Status status, String q,
                                             Integer page, Integer size, String sort) {
        access.require(apartmentId, Permission.MEMBERS_READ);
        Pageable pageable = Paging.of(page, size, sort, SORT, Sort.by("createdAt"));
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
        Page<Membership> result = memberships.search(apartmentId, role, status, like, pageable);
        return PageResponse.of(result, toResponses(apartmentId, result.getContent())::get);
    }

    @Transactional(readOnly = true)
    public MemberResponse get(UUID apartmentId, UUID membershipId) {
        access.require(apartmentId, Permission.MEMBERS_READ);
        Membership m = load(apartmentId, membershipId);
        return toResponses(apartmentId, List.of(m)).get(m);
    }

    @Transactional
    public MemberResponse create(UUID apartmentId, CreateMemberRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.MEMBERS_WRITE);
        Apartment apartment = apartments.findById(apartmentId).orElseThrow(() -> ApiException.notFound("TENANT_NOT_FOUND"));
        UserDirectory.Identity identity = UserDirectory.normalize(req.email(), req.mobile());
        User user = directory.findOrCreate(req.fullName(), identity, apartment.getDefaultLocale());

        Membership membership = memberships.findByApartmentIdAndUserIdAndRole(apartmentId, user.getId(), req.role()).orElse(null);
        if (membership != null && membership.getStatus() != Membership.Status.REVOKED) {
            throw ApiException.conflict("MEMBERSHIP_EXISTS", "This person already has this role in the society");
        }
        if (membership == null) {
            membership = memberships.save(new Membership(apartmentId, user.getId(), req.role(), actor.userId()));
        } else {
            membership.setStatus(Membership.Status.INVITED);
        }
        audit.record(apartmentId, "MEMBERSHIP_CREATED", "MEMBERSHIP", membership.getId(), Map.of("role", req.role().name()));
        if (req.flatAssignments() != null) {
            for (FlatAssignmentRequest a : req.flatAssignments()) {
                assign(apartmentId, membership, a, actor.userId());
            }
        }
        invitations.issue(apartment, membership, user, actor.userId());
        return toResponses(apartmentId, List.of(membership)).get(membership);
    }

    @Transactional
    public MemberResponse updateStatus(UUID apartmentId, UUID membershipId, MemberDtos.UpdateMemberRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.MEMBERS_WRITE);
        Membership m = load(apartmentId, membershipId);
        checkVersion(m.getVersion(), req.version());
        Membership.Status from = m.getStatus();
        Membership.Status to = req.status();
        if (from == to) {
            return toResponses(apartmentId, List.of(m)).get(m);
        }
        boolean allowed = (to == Membership.Status.REVOKED)
                || (from == Membership.Status.REVOKED && to == Membership.Status.ACTIVE
                && users.findById(m.getUserId()).map(u -> u.getStatus() == User.Status.ACTIVE).orElse(false));
        if (!allowed) {
            throw ApiException.unprocessable("INVALID_STATUS_TRANSITION", "Status change not allowed: " + from + " -> " + to);
        }
        if (to == Membership.Status.REVOKED && m.getRole() == Role.APARTMENT_ADMIN && from == Membership.Status.ACTIVE
                && memberships.countByApartmentIdAndRoleAndStatus(apartmentId, Role.APARTMENT_ADMIN, Membership.Status.ACTIVE) <= 1) {
            throw ApiException.unprocessable("LAST_ADMIN", "A society must keep at least one active administrator");
        }
        if (to == Membership.Status.REVOKED) {
            invitationRepo.findByApartmentIdAndMembershipIdOrderByCreatedAtDesc(apartmentId, m.getId())
                    .forEach(i -> i.expire(clock.instant()));
        }
        m.setStatus(to);
        audit.record(apartmentId, "MEMBERSHIP_STATUS_CHANGED", "MEMBERSHIP", m.getId(),
                Map.of("from", from.name(), "to", to.name(), "role", m.getRole().name(), "byUser", String.valueOf(actor.userId())));
        memberships.saveAndFlush(m);
        return toResponses(apartmentId, List.of(m)).get(m);
    }

    @Transactional
    public MemberResponse resendInvitation(UUID apartmentId, UUID membershipId) {
        TenantPrincipal actor = access.require(apartmentId, Permission.MEMBERS_WRITE);
        Membership m = load(apartmentId, membershipId);
        if (m.getStatus() != Membership.Status.INVITED) {
            throw ApiException.unprocessable("NOT_INVITED", "Only pending invitations can be resent");
        }
        Apartment apartment = apartments.findById(apartmentId).orElseThrow();
        User user = users.findById(m.getUserId()).orElseThrow();
        invitations.issue(apartment, m, user, actor.userId());
        return toResponses(apartmentId, List.of(m)).get(m);
    }

    @Transactional
    public AssignmentResponse addAssignment(UUID apartmentId, UUID flatId, UUID membershipId,
                                            FlatMember.Relationship relationship, LocalDate startDate, boolean billingResponsible) {
        TenantPrincipal actor = access.require(apartmentId, Permission.MEMBERS_WRITE);
        Membership m = load(apartmentId, membershipId);
        FlatMember fm = assign(apartmentId, m, new FlatAssignmentRequest(flatId, relationship, startDate, billingResponsible), actor.userId());
        return toAssignment(fm, flatLabels.labels(apartmentId, List.of(flatId)));
    }

    @Transactional
    public AssignmentResponse updateAssignment(UUID apartmentId, UUID flatId, UUID assignmentId, MemberDtos.EndAssignmentRequest req) {
        access.require(apartmentId, Permission.MEMBERS_WRITE);
        FlatMember fm = flatMembers.findByApartmentIdAndId(apartmentId, assignmentId)
                .filter(x -> x.getFlatId().equals(flatId))
                .orElseThrow(() -> ApiException.notFound("ASSIGNMENT_NOT_FOUND"));
        checkVersion(fm.getVersion(), req.version());
        Map<String, Object> changes = new LinkedHashMap<>();
        if (req.endDate() != null) {
            if (req.endDate().isBefore(fm.getStartDate())) {
                throw ApiException.unprocessable("INVALID_DATE_RANGE", "End date is before start date");
            }
            fm.setEndDate(req.endDate());
            changes.put("endDate", req.endDate().toString());
        }
        if (req.billingResponsible() != null && req.billingResponsible() != fm.isBillingResponsible()) {
            if (req.billingResponsible() && fm.getEndDate() == null && flatMembers.hasOpenBillingResponsible(apartmentId, flatId)) {
                throw ApiException.conflict("BILLING_RESPONSIBLE_EXISTS", "This flat already has a billing-responsible member");
            }
            fm.setBillingResponsible(req.billingResponsible());
            changes.put("billingResponsible", req.billingResponsible());
        }
        audit.record(apartmentId, "FLAT_ASSIGNMENT_UPDATED", "FLAT_MEMBER", fm.getId(), changes);
        return toAssignment(flatMembers.saveAndFlush(fm), flatLabels.labels(apartmentId, List.of(flatId)));
    }

    /** Shared by member creation and import. Validates the flat belongs to the same tenant. */
    @Transactional(propagation = Propagation.MANDATORY)
    public FlatMember assign(UUID apartmentId, Membership membership, FlatAssignmentRequest a, UUID actorId) {
        flats.findByApartmentIdAndId(apartmentId, a.flatId()).orElseThrow(() -> ApiException.notFound("FLAT_NOT_FOUND"));
        if (a.billingResponsible() && flatMembers.hasOpenBillingResponsible(apartmentId, a.flatId())) {
            throw ApiException.conflict("BILLING_RESPONSIBLE_EXISTS", "This flat already has a billing-responsible member");
        }
        FlatMember fm = flatMembers.save(new FlatMember(apartmentId, a.flatId(), membership.getId(), a.relationship(),
                a.startDate() == null ? today() : a.startDate(), a.billingResponsible(), actorId));
        audit.recordAs(actorId, apartmentId, "FLAT_ASSIGNED", "FLAT_MEMBER", fm.getId(), Map.of(
                "flatId", a.flatId().toString(), "membershipId", membership.getId().toString(),
                "relationship", a.relationship().name(), "billingResponsible", a.billingResponsible()));
        return fm;
    }

    private Membership load(UUID apartmentId, UUID membershipId) {
        return memberships.findByApartmentIdAndId(apartmentId, membershipId)
                .orElseThrow(() -> ApiException.notFound("MEMBER_NOT_FOUND"));
    }

    static void checkVersion(Long current, Long supplied) {
        if (!Objects.equals(current, supplied)) {
            throw ApiException.conflict("STALE_VERSION", "The record was changed by someone else; reload and retry");
        }
    }

    private Map<Membership, MemberResponse> toResponses(UUID apartmentId, List<Membership> list) {
        Set<UUID> userIds = list.stream().map(Membership::getUserId).collect(Collectors.toSet());
        Map<UUID, User> userById = users.findAllById(userIds).stream().collect(Collectors.toMap(User::getId, Function.identity()));
        List<UUID> ids = list.stream().map(Membership::getId).toList();
        List<FlatMember> assignments = ids.isEmpty() ? List.of() : flatMembers.findByApartmentIdAndMembershipIdIn(apartmentId, ids);
        Set<UUID> flatIds = new HashSet<>();
        assignments.forEach(a -> flatIds.add(a.getFlatId()));
        Map<UUID, String> labels = flatLabels.labels(apartmentId, flatIds);
        Map<Membership, MemberResponse> out = new LinkedHashMap<>();
        for (Membership m : list) {
            User u = userById.get(m.getUserId());
            List<AssignmentResponse> mine = assignments.stream().filter(a -> a.getMembershipId().equals(m.getId()))
                    .map(a -> toAssignment(a, labels)).toList();
            InvitationSummary inv = invitationRepo.findByApartmentIdAndMembershipIdOrderByCreatedAtDesc(apartmentId, m.getId())
                    .stream().findFirst()
                    .map(i -> new InvitationSummary(i.getChannel(), i.getDeliveryStatus(), i.getExpiresAt(), i.getConsumedAt() != null))
                    .orElse(null);
            out.put(m, new MemberResponse(m.getId(), m.getUserId(), u.getFullName(), u.getEmail(), u.getMobile(), m.getRole(),
                    m.getStatus(), m.getVersion(), mine, inv));
        }
        return out;
    }

    private static AssignmentResponse toAssignment(FlatMember a, Map<UUID, String> labels) {
        return new AssignmentResponse(a.getId(), a.getFlatId(), labels.get(a.getFlatId()), a.getMembershipId(), a.getRelationship(),
                a.isBillingResponsible(), a.getStartDate(), a.getEndDate(), a.getVersion());
    }
}
