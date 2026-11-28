package com.mananivaas.tenancy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.identity.User;
import com.mananivaas.identity.UserRepository;
import com.mananivaas.membership.FlatMember;
import com.mananivaas.membership.FlatMemberRepository;
import com.mananivaas.membership.Membership;
import com.mananivaas.membership.MembershipRepository;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Service
public class FlatService {
    private static final Map<String, String> SORT = Map.of("flatCode", "flatCode", "createdAt", "createdAt");

    public static final String CODE_REGEX = "^[A-Za-z0-9][A-Za-z0-9/-]{0,19}$";

    public record BlockRequest(@NotBlank @Pattern(regexp = CODE_REGEX) String code, @Size(max = 100) String name) {
    }

    public record BlockResponse(UUID id, String code, String name) {
    }

    public record CreateFlatRequest(UUID blockId, @NotBlank @Pattern(regexp = CODE_REGEX) String flatCode,
                                    @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal areaSqft) {
    }

    public record UpdateFlatRequest(@DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal areaSqft,
                                    Boolean active, @NotNull Long version) {
    }

    public record OccupantView(UUID assignmentId, UUID membershipId, String fullName, FlatMember.Relationship relationship,
                               LocalDate startDate, LocalDate endDate, boolean billingResponsible, Long version) {
    }

    public record OpeningBalanceView(UUID id, BigDecimal amount, LocalDate asOfDate, String source) {
    }

    public record FlatResponse(UUID id, UUID blockId, String blockCode, String flatCode, String label, BigDecimal areaSqft,
                               boolean active, Long version) {
    }

    public record FlatDetailResponse(FlatResponse flat, List<OccupantView> occupants, List<OpeningBalanceView> openingBalances) {
    }

    private final FlatRepository flats;
    private final BlockRepository blocks;
    private final FlatMemberRepository flatMembers;
    private final MembershipRepository memberships;
    private final UserRepository users;
    private final FlatOpeningBalanceRepository openingBalances;
    private final TenantAccess access;
    private final AuditService audit;
    private final Clock clock;

    public FlatService(FlatRepository flats, BlockRepository blocks, FlatMemberRepository flatMembers,
                       MembershipRepository memberships, UserRepository users, FlatOpeningBalanceRepository openingBalances,
                       TenantAccess access, AuditService audit, Clock clock) {
        this.flats = flats;
        this.blocks = blocks;
        this.flatMembers = flatMembers;
        this.memberships = memberships;
        this.users = users;
        this.openingBalances = openingBalances;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
    }

    // ---- blocks ----

    @Transactional(readOnly = true)
    public List<BlockResponse> listBlocks(UUID apartmentId) {
        access.require(apartmentId, Permission.FLATS_READ_OWN);
        return blocks.findByApartmentIdOrderByCode(apartmentId).stream()
                .map(b -> new BlockResponse(b.getId(), b.getCode(), b.getName())).toList();
    }

    @Transactional
    public BlockResponse createBlock(UUID apartmentId, BlockRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.FLATS_WRITE);
        String code = req.code().trim().toUpperCase(Locale.ROOT);
        if (blocks.findByApartmentIdAndCode(apartmentId, code).isPresent()) {
            throw ApiException.conflict("BLOCK_EXISTS", "A block with this code already exists");
        }
        Block b = blocks.save(new Block(apartmentId, code, req.name(), actor.userId()));
        audit.record(apartmentId, "BLOCK_CREATED", "BLOCK", b.getId(), Map.of("code", code));
        return new BlockResponse(b.getId(), b.getCode(), b.getName());
    }

    // ---- flats ----

    @Transactional(readOnly = true)
    public PageResponse<FlatResponse> list(UUID apartmentId, UUID blockId, Boolean active, String q,
                                           Integer page, Integer size, String sort) {
        TenantPrincipal p = access.require(apartmentId, Permission.FLATS_READ_OWN);
        Pageable pageable = Paging.of(page, size, sort, SORT, Sort.by("flatCode"));
        Map<UUID, String> blockCodes = blocks.findByApartmentIdOrderByCode(apartmentId).stream()
                .collect(Collectors.toMap(Block::getId, Block::getCode));
        Page<Flat> result;
        if (p.residentOnly()) {
            // Residents only ever see flats assigned to them; filters apply in memory (a handful of rows).
            List<Flat> own = flats.findAssigned(apartmentId, p.membershipByRole().values(), today()).stream()
                    .filter(f -> blockId == null || blockId.equals(f.getBlockId()))
                    .filter(f -> active == null || active == f.isActive())
                    .toList();
            int from = (int) Math.min(pageable.getOffset(), own.size());
            int to = Math.min(from + pageable.getPageSize(), own.size());
            result = new PageImpl<>(own.subList(from, to), pageable, own.size());
        } else {
            String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
            result = flats.search(apartmentId, blockId, active, like, pageable);
        }
        return PageResponse.of(result, f -> toResponse(f, blockCodes));
    }

    @Transactional(readOnly = true)
    public FlatDetailResponse get(UUID apartmentId, UUID flatId) {
        TenantPrincipal p = access.require(apartmentId, Permission.FLATS_READ_OWN);
        Flat flat = flats.findByApartmentIdAndId(apartmentId, flatId).orElseThrow(() -> ApiException.notFound("FLAT_NOT_FOUND"));
        if (p.residentOnly()) {
            boolean own = flats.findAssigned(apartmentId, p.membershipByRole().values(), today()).stream()
                    .anyMatch(f -> f.getId().equals(flatId));
            if (!own) {
                throw ApiException.notFound("FLAT_NOT_FOUND"); // do not reveal neighbours' flats
            }
        }
        Map<UUID, String> blockCodes = blocks.findByApartmentIdOrderByCode(apartmentId).stream()
                .collect(Collectors.toMap(Block::getId, Block::getCode));
        List<OccupantView> occupants = List.of();
        if (!p.residentOnly()) {
            List<FlatMember> fms = flatMembers.findByApartmentIdAndFlatIdOrderByStartDate(apartmentId, flatId);
            Map<UUID, Membership> mById = new LinkedHashMap<>();
            fms.forEach(fm -> memberships.findByApartmentIdAndId(apartmentId, fm.getMembershipId()).ifPresent(m -> mById.put(m.getId(), m)));
            Map<UUID, User> uById = users.findAllById(mById.values().stream().map(Membership::getUserId).toList()).stream()
                    .collect(Collectors.toMap(User::getId, Function.identity()));
            occupants = fms.stream().map(fm -> {
                Membership m = mById.get(fm.getMembershipId());
                String name = m == null ? null : uById.get(m.getUserId()).getFullName();
                return new OccupantView(fm.getId(), fm.getMembershipId(), name, fm.getRelationship(), fm.getStartDate(),
                        fm.getEndDate(), fm.isBillingResponsible(), fm.getVersion());
            }).toList();
        }
        List<OpeningBalanceView> balances = openingBalances.findByApartmentIdAndFlatId(apartmentId, flatId).stream()
                .map(b -> new OpeningBalanceView(b.getId(), b.getAmount(), b.getAsOfDate(), b.getSource())).toList();
        return new FlatDetailResponse(toResponse(flat, blockCodes), occupants, balances);
    }

    @Transactional
    public FlatResponse create(UUID apartmentId, CreateFlatRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.FLATS_WRITE);
        Block block = null;
        if (req.blockId() != null) {
            block = blocks.findByApartmentIdAndId(apartmentId, req.blockId()).orElseThrow(() -> ApiException.notFound("BLOCK_NOT_FOUND"));
        }
        String code = req.flatCode().trim().toUpperCase(Locale.ROOT);
        UUID blockId = block == null ? null : block.getId();
        boolean exists = flats.findByApartmentId(apartmentId).stream()
                .anyMatch(f -> Objects.equals(f.getBlockId(), blockId) && f.getFlatCode().equals(code));
        if (exists) {
            throw ApiException.conflict("FLAT_EXISTS", "A flat with this code already exists in this block");
        }
        Flat f = flats.save(new Flat(apartmentId, blockId, code, req.areaSqft(), actor.userId()));
        audit.record(apartmentId, "FLAT_CREATED", "FLAT", f.getId(), Map.of("flatCode", code,
                "blockId", String.valueOf(blockId), "areaSqft", String.valueOf(req.areaSqft())));
        Map<UUID, String> codes = block == null ? Map.of() : Map.of(block.getId(), block.getCode());
        return toResponse(f, codes);
    }

    @Transactional
    public FlatResponse update(UUID apartmentId, UUID flatId, UpdateFlatRequest req) {
        access.require(apartmentId, Permission.FLATS_WRITE);
        Flat f = flats.findByApartmentIdAndId(apartmentId, flatId).orElseThrow(() -> ApiException.notFound("FLAT_NOT_FOUND"));
        if (!Objects.equals(f.getVersion(), req.version())) {
            throw ApiException.conflict("STALE_VERSION", "The record was changed by someone else; reload and retry");
        }
        Map<String, Object> changes = new LinkedHashMap<>();
        if (req.areaSqft() != null && (f.getAreaSqft() == null || req.areaSqft().compareTo(f.getAreaSqft()) != 0)) {
            changes.put("areaSqft", Map.of("from", String.valueOf(f.getAreaSqft()), "to", req.areaSqft().toPlainString()));
            f.setAreaSqft(req.areaSqft());
        }
        if (req.active() != null && req.active() != f.isActive()) {
            changes.put("active", Map.of("from", f.isActive(), "to", req.active()));
            f.setActive(req.active());
        }
        if (!changes.isEmpty()) {
            audit.record(apartmentId, "FLAT_UPDATED", "FLAT", f.getId(), changes);
        }
        Map<UUID, String> blockCodes = blocks.findByApartmentIdOrderByCode(apartmentId).stream()
                .collect(Collectors.toMap(Block::getId, Block::getCode));
        return toResponse(flats.saveAndFlush(f), blockCodes);
    }

    private static FlatResponse toResponse(Flat f, Map<UUID, String> blockCodes) {
        String blockCode = f.getBlockId() == null ? null : blockCodes.get(f.getBlockId());
        return new FlatResponse(f.getId(), f.getBlockId(), blockCode, f.getFlatCode(), FlatLabels.label(blockCode, f.getFlatCode()),
                f.getAreaSqft(), f.isActive(), f.getVersion());
    }
}
