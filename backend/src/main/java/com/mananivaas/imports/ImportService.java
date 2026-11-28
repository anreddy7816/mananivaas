package com.mananivaas.imports;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.audit.AuditService;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.util.CsvSafe;
import com.mananivaas.common.util.Tokens;
import com.mananivaas.identity.User;
import com.mananivaas.identity.UserDirectory;
import com.mananivaas.membership.InvitationService;
import com.mananivaas.membership.MemberDtos.FlatAssignmentRequest;
import com.mananivaas.membership.MemberService;
import com.mananivaas.membership.Membership;
import com.mananivaas.membership.MembershipRepository;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.Role;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.tenancy.Apartment;
import com.mananivaas.tenancy.ApartmentRepository;
import com.mananivaas.tenancy.Block;
import com.mananivaas.tenancy.BlockRepository;
import com.mananivaas.tenancy.Flat;
import com.mananivaas.tenancy.FlatOpeningBalance;
import com.mananivaas.tenancy.FlatOpeningBalanceRepository;
import com.mananivaas.tenancy.FlatRepository;

/**
 * Flat/member onboarding import: upload &rarr; preview (validated, nothing created) &rarr; commit (all
 * or nothing, re-validated against the current database inside the commit transaction).
 */
@Service
public class ImportService {
    private static final int PREVIEW_ROWS = 100;
    private static final int MAX_STORED_ERRORS = 2000;

    public record Summary(int flatsToCreate, int blocksToCreate, int membersToInvite, int assignments,
                          int flatsWithArrears, BigDecimal arrearsTotal) {
    }

    public record PreviewResponse(UUID importId, String fileName, ImportBatch.Status status, int totalRows, int errorRows,
                                  List<String> fileErrors, List<String> warnings, List<ImportValidator.RowError> errors,
                                  List<ImportValidator.ValidRow> sample, Summary summary, boolean committable) {
    }

    public record CommitResponse(UUID importId, ImportBatch.Status status, int flatsCreated, int blocksCreated,
                                 int membershipsInvited, int assignmentsCreated, int openingBalancesCreated) {
    }

    record Stored(List<String> headers, List<RawRow> rows) {
    }

    private final ImportBatchRepository batches;
    private final FlatRepository flats;
    private final BlockRepository blocks;
    private final FlatOpeningBalanceRepository openingBalances;
    private final MembershipRepository memberships;
    private final ApartmentRepository apartments;
    private final UserDirectory directory;
    private final MemberService memberService;
    private final InvitationService invitations;
    private final TenantAccess access;
    private final AuditService audit;
    private final ObjectMapper json;
    private final Clock clock;

    public ImportService(ImportBatchRepository batches, FlatRepository flats, BlockRepository blocks,
                         FlatOpeningBalanceRepository openingBalances, MembershipRepository memberships,
                         ApartmentRepository apartments, UserDirectory directory, MemberService memberService,
                         InvitationService invitations, TenantAccess access, AuditService audit, ObjectMapper json, Clock clock) {
        this.batches = batches;
        this.flats = flats;
        this.blocks = blocks;
        this.openingBalances = openingBalances;
        this.memberships = memberships;
        this.apartments = apartments;
        this.directory = directory;
        this.memberService = memberService;
        this.invitations = invitations;
        this.access = access;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
    }

    @Transactional
    public PreviewResponse preview(UUID apartmentId, String fileName, byte[] bytes) {
        TenantPrincipal actor = access.require(apartmentId, Permission.IMPORT);
        ImportFileParser.Parsed parsed = ImportFileParser.parse(bytes, fileName);
        String hash = Tokens.sha256(bytes);
        ImportValidator.Result result = ImportValidator.validate(parsed.headers(), parsed.rows(), existing(apartmentId), today());
        List<String> fileErrors = new java.util.ArrayList<>(result.fileErrors());
        if (batches.existsByApartmentIdAndFileHashAndStatus(apartmentId, hash, ImportBatch.Status.COMMITTED)) {
            fileErrors.add("DUPLICATE_IMPORT");
        }
        String safeName = sanitizeFileName(fileName);
        ImportBatch batch = batches.save(new ImportBatch(apartmentId, safeName, hash, parsed.rows().size(), result.errorRowCount(),
                write(new Stored(parsed.headers(), parsed.rows())), write(errorsDoc(result.errors(), fileErrors, result.warnings())),
                actor.userId()));
        audit.record(apartmentId, "IMPORT_PREVIEWED", "IMPORT", batch.getId(),
                Map.of("fileName", safeName, "rows", parsed.rows().size(), "errorRows", result.errorRowCount()));
        return toPreview(batch, result, fileErrors, apartmentId);
    }

    @Transactional(readOnly = true)
    public PreviewResponse get(UUID apartmentId, UUID importId) {
        access.require(apartmentId, Permission.IMPORT);
        ImportBatch batch = batches.findByApartmentIdAndId(apartmentId, importId).orElseThrow(() -> ApiException.notFound("IMPORT_NOT_FOUND"));
        Stored stored = read(batch.getRowsJson(), Stored.class);
        ImportValidator.Result result = ImportValidator.validate(stored.headers(), stored.rows(), existing(apartmentId), today());
        Map<String, Object> doc = read(batch.getErrorsJson(), new TypeReference<>() { });
        @SuppressWarnings("unchecked")
        List<String> fileErrors = (List<String>) doc.getOrDefault("fileErrors", List.of());
        if (batch.getStatus() == ImportBatch.Status.COMMITTED) {
            // After commit the flats exist, so re-validation would report them; show stored state instead.
            return new PreviewResponse(batch.getId(), batch.getFileName(), batch.getStatus(), batch.getTotalRows(), batch.getErrorRows(),
                    fileErrors, List.of(), List.of(), List.of(), null, false);
        }
        return toPreview(batch, result, fileErrors, apartmentId);
    }

    @Transactional
    public CommitResponse commit(UUID apartmentId, UUID importId) {
        TenantPrincipal actor = access.require(apartmentId, Permission.IMPORT);
        ImportBatch batch = batches.lockForCommit(apartmentId, importId).orElseThrow(() -> ApiException.notFound("IMPORT_NOT_FOUND"));
        if (batch.getStatus() != ImportBatch.Status.PREVIEWED) {
            throw ApiException.conflict("IMPORT_ALREADY_COMMITTED", "This import has already been committed");
        }
        if (batches.existsByApartmentIdAndFileHashAndStatus(apartmentId, batch.getFileHash(), ImportBatch.Status.COMMITTED)) {
            throw ApiException.conflict("DUPLICATE_IMPORT", "An identical file was already imported");
        }
        Stored stored = read(batch.getRowsJson(), Stored.class);
        ImportValidator.Result result = ImportValidator.validate(stored.headers(), stored.rows(), existing(apartmentId), today());
        if (!result.ok()) {
            throw ApiException.unprocessable("IMPORT_HAS_ERRORS",
                    "The import has " + result.errorRowCount() + " row(s) with errors; fix the file and preview again");
        }

        Apartment apartment = apartments.findById(apartmentId).orElseThrow();
        UUID actorId = actor.userId();
        Map<String, Block> blockByCode = blocks.findByApartmentIdOrderByCode(apartmentId).stream()
                .collect(Collectors.toMap(Block::getCode, b -> b));
        int blocksCreated = 0;
        Map<String, Flat> flatByKey = new LinkedHashMap<>();
        Map<String, Membership> membershipByIdentity = new HashMap<>();
        Set<UUID> toInvite = new HashSet<>();
        Map<UUID, User> userByMembership = new HashMap<>();
        int assignments = 0;
        int balances = 0;

        for (ImportValidator.ValidRow row : result.rows()) {
            Block block = null;
            if (row.blockCode() != null) {
                block = blockByCode.get(row.blockCode());
                if (block == null) {
                    block = blocks.save(new Block(apartmentId, row.blockCode(), null, actorId));
                    blockByCode.put(row.blockCode(), block);
                    blocksCreated++;
                }
            }
            Flat flat = flatByKey.get(row.flatKey());
            if (flat == null) {
                flat = flats.save(new Flat(apartmentId, block == null ? null : block.getId(), row.flatCode(), row.areaSqft(), actorId));
                flatByKey.put(row.flatKey(), flat);
            } else if (flat.getAreaSqft() == null && row.areaSqft() != null) {
                flat.setAreaSqft(row.areaSqft());
            }
            if (row.openingArrears() != null) {
                openingBalances.save(new FlatOpeningBalance(apartmentId, flat.getId(), row.openingArrears(), row.arrearsAsOf(),
                        "IMPORT", batch.getId(), actorId));
                balances++;
            }
            if (row.hasMember()) {
                Membership m = membershipByIdentity.get(row.identityKey());
                if (m == null) {
                    User user = directory.findOrCreate(row.memberName(), new UserDirectory.Identity(row.email(), row.mobile()),
                            apartment.getDefaultLocale());
                    m = memberships.findByApartmentIdAndUserIdAndRole(apartmentId, user.getId(), Role.RESIDENT).orElse(null);
                    if (m == null) {
                        m = memberships.save(new Membership(apartmentId, user.getId(), Role.RESIDENT, actorId));
                        toInvite.add(m.getId());
                    } else if (m.getStatus() == Membership.Status.REVOKED) {
                        m.setStatus(Membership.Status.INVITED);
                        toInvite.add(m.getId());
                    }
                    membershipByIdentity.put(row.identityKey(), m);
                    userByMembership.put(m.getId(), user);
                }
                memberService.assign(apartmentId, m, new FlatAssignmentRequest(flat.getId(), row.relationship(),
                        row.occupancyStart(), row.billingResponsible()), actorId);
                assignments++;
            }
        }
        for (Membership m : membershipByIdentity.values()) {
            if (toInvite.contains(m.getId())) {
                invitations.issue(apartment, m, userByMembership.get(m.getId()), actorId);
            }
        }
        Instant now = clock.instant();
        batch.markCommitted(actorId, now);
        audit.record(apartmentId, "IMPORT_COMMITTED", "IMPORT", batch.getId(), Map.of(
                "flatsCreated", flatByKey.size(), "blocksCreated", blocksCreated, "membershipsInvited", toInvite.size(),
                "assignments", assignments, "openingBalances", balances));
        return new CommitResponse(batch.getId(), batch.getStatus(), flatByKey.size(), blocksCreated, toInvite.size(), assignments, balances);
    }

    /** Row-level error file. Values are formula-escaped (spec §2 Exports). */
    @Transactional(readOnly = true)
    public String errorsCsv(UUID apartmentId, UUID importId) {
        access.require(apartmentId, Permission.IMPORT);
        ImportBatch batch = batches.findByApartmentIdAndId(apartmentId, importId).orElseThrow(() -> ApiException.notFound("IMPORT_NOT_FOUND"));
        Map<String, Object> doc = read(batch.getErrorsJson(), new TypeReference<>() { });
        StringBuilder sb = new StringBuilder("﻿"); // BOM so Excel opens UTF-8 (Telugu) correctly
        sb.append(CsvSafe.row("row", "column", "code", "message", "value"));
        @SuppressWarnings("unchecked")
        List<String> fileErrors = (List<String>) doc.getOrDefault("fileErrors", List.of());
        fileErrors.forEach(fe -> sb.append(CsvSafe.row("", "", fe, "File-level problem", "")));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> errors = (List<Map<String, Object>>) doc.getOrDefault("errors", List.of());
        errors.forEach(e -> sb.append(CsvSafe.row(e.get("row"), e.get("column"), e.get("code"), e.get("message"), e.get("value"))));
        return sb.toString();
    }

    // ---- helpers ----

    private ImportValidator.Existing existing(UUID apartmentId) {
        Map<UUID, String> blockCodeById = blocks.findByApartmentIdOrderByCode(apartmentId).stream()
                .collect(Collectors.toMap(Block::getId, Block::getCode));
        Set<String> keys = flats.findByApartmentId(apartmentId).stream()
                .map(f -> (f.getBlockId() == null ? "" : blockCodeById.get(f.getBlockId())) + "|" + f.getFlatCode())
                .collect(Collectors.toSet());
        return new ImportValidator.Existing() {
            @Override
            public boolean flatExists(String blockCode, String flatCode) {
                return keys.contains((blockCode == null ? "" : blockCode) + "|" + flatCode);
            }

            @Override
            public boolean identityConflict(String email, String mobile) {
                try {
                    directory.find(new UserDirectory.Identity(email, mobile));
                    return false;
                } catch (ApiException e) {
                    return "IDENTITY_CONFLICT".equals(e.code());
                }
            }
        };
    }

    private PreviewResponse toPreview(ImportBatch batch, ImportValidator.Result result, List<String> fileErrors, UUID apartmentId) {
        Set<String> existingBlocks = blocks.findByApartmentIdOrderByCode(apartmentId).stream().map(Block::getCode).collect(Collectors.toSet());
        List<ImportValidator.ValidRow> rows = result.rows();
        int flatsToCreate = (int) rows.stream().map(ImportValidator.ValidRow::flatKey).distinct().count();
        int blocksToCreate = (int) rows.stream().map(ImportValidator.ValidRow::blockCode).filter(Objects::nonNull)
                .filter(c -> !existingBlocks.contains(c)).distinct().count();
        int members = (int) rows.stream().filter(ImportValidator.ValidRow::hasMember).map(ImportValidator.ValidRow::identityKey).distinct().count();
        int assignments = (int) rows.stream().filter(ImportValidator.ValidRow::hasMember).count();
        List<ImportValidator.ValidRow> withArrears = rows.stream().filter(r -> r.openingArrears() != null).toList();
        BigDecimal arrears = withArrears.stream().map(ImportValidator.ValidRow::openingArrears).reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2);
        Summary summary = new Summary(flatsToCreate, blocksToCreate, members, assignments, withArrears.size(), arrears);
        boolean committable = batch.getStatus() == ImportBatch.Status.PREVIEWED && result.ok() && fileErrors.isEmpty();
        List<ImportValidator.RowError> errors = result.errors().size() > MAX_STORED_ERRORS
                ? result.errors().subList(0, MAX_STORED_ERRORS) : result.errors();
        return new PreviewResponse(batch.getId(), batch.getFileName(), batch.getStatus(), batch.getTotalRows(), result.errorRowCount(),
                fileErrors, result.warnings(), errors, rows.stream().limit(PREVIEW_ROWS).toList(), summary, committable);
    }

    private Map<String, Object> errorsDoc(List<ImportValidator.RowError> errors, List<String> fileErrors, List<String> warnings) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("fileErrors", fileErrors);
        doc.put("warnings", warnings);
        doc.put("errors", errors.size() > MAX_STORED_ERRORS ? errors.subList(0, MAX_STORED_ERRORS) : errors);
        return doc;
    }

    static String sanitizeFileName(String name) {
        if (name == null || name.isBlank()) {
            return "upload";
        }
        String base = name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        base = base.replaceAll("[^\\p{L}\\p{N}._ -]", "_");
        return base.length() > 200 ? base.substring(0, 200) : base;
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String s, Class<T> type) {
        try {
            return json.readValue(s, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String s, TypeReference<T> type) {
        try {
            return json.readValue(s, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
