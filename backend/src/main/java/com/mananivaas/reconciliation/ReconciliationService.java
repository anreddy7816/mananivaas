package com.mananivaas.reconciliation;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.cashbook.CashbookService;
import com.mananivaas.cashbook.FinancialAccount;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.util.Tokens;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Bank statement import and reconciliation (spec §2):
 * <ul>
 *   <li>preview parses with an explicit column mapping, flags row errors and lines already imported,
 *       and writes no statement lines; the same committed file is rejected;</li>
 *   <li>commit re-parses the stored rows, is all-or-nothing, skips overlapping lines by fingerprint and
 *       suggests matches (amount + date window, reference when available), flagging ambiguity;</li>
 *   <li>a match is confirmed only by an authorized person, may combine several cashbook entries whose
 *       total equals the bank line, and each cashbook entry can be matched once.</li>
 * </ul>
 * Matching never moves money: it links bank evidence to cashbook entries that already exist.
 */
@Service
public class ReconciliationService {
    static final int DATE_WINDOW_DAYS = 5;
    private static final int PREVIEW_LINES = 200;

    public record PreviewLine(int lineNo, LocalDate date, BigDecimal amount, String reference, String description,
                              String status, List<String> errors) {
    }

    public record PreviewResponse(UUID importId, UUID accountId, String fileName, BankImport.Status status, int totalRows,
                                  int validRows, int errorRows, int duplicateRows, List<PreviewLine> lines) {
    }

    public record CommitResponse(UUID importId, int inserted, int duplicates, int suggested, int ambiguous, int unmatched) {
    }

    public record Candidate(UUID entryId, LocalDate effectiveDate, BigDecimal amount, String eventKind, String description,
                            String reference, boolean referenceMatch) {
    }

    public record LineView(UUID id, UUID accountId, int lineNo, LocalDate date, BigDecimal amount, String reference,
                           String description, BankStatementLine.MatchingStatus status, UUID suggestedEntryId,
                           List<Candidate> candidates) {
    }

    public record EntryView(UUID id, LocalDate effectiveDate, BigDecimal amount, String eventKind, String description) {
    }

    public record UnmatchedResponse(UUID accountId, List<LineView> lines, List<EntryView> unmatchedEntries) {
    }

    public record MatchRequest(@NotNull UUID bankLineId, @NotEmpty @Size(max = 50) List<@NotNull UUID> cashbookEntryIds) {
    }

    public record MatchResponse(UUID bankLineId, BankStatementLine.MatchingStatus status, List<UUID> cashbookEntryIds) {
    }

    public record IgnoreRequest(@NotBlank @Size(max = 300) String reason) {
    }

    private final BankImportRepository imports;
    private final BankStatementLineRepository lines;
    private final ReconciliationMatchRepository matches;
    private final CashbookService cashbook;
    private final TenantAccess access;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ReconciliationService(BankImportRepository imports, BankStatementLineRepository lines, ReconciliationMatchRepository matches,
                                 CashbookService cashbook, TenantAccess access, AuditService audit, JdbcTemplate jdbc, Clock clock) {
        this.imports = imports;
        this.lines = lines;
        this.matches = matches;
        this.cashbook = cashbook;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ import

    @Transactional
    public PreviewResponse preview(UUID apartmentId, UUID accountId, String fileName, byte[] content, BankStatementParser.Mapping mapping) {
        TenantPrincipal actor = access.require(apartmentId, Permission.RECONCILE);
        FinancialAccount account = cashbook.requireAccount(apartmentId, accountId);
        if (account.getType() == FinancialAccount.Type.CASH) {
            throw ApiException.unprocessable("ACCOUNT_TYPE_INVALID", "Bank statements can only be imported into bank or clearing accounts");
        }
        String hash = Tokens.sha256(content);
        if (imports.existsByApartmentIdAndAccountIdAndFileHashAndStatus(apartmentId, accountId, hash, BankImport.Status.COMMITTED)) {
            throw ApiException.conflict("DUPLICATE_STATEMENT", "This statement file was already imported for this account");
        }
        List<List<String>> rows = BankStatementParser.readCsv(content);
        List<BankStatementParser.ParsedLine> parsed = BankStatementParser.parse(rows, mapping, accountId);
        Set<String> existing = existingFingerprints(apartmentId, accountId, parsed);
        int errors = (int) parsed.stream().filter(l -> !l.valid()).count();
        int duplicates = (int) parsed.stream().filter(l -> l.valid() && existing.contains(l.fingerprint())).count();
        String safeName = sanitize(fileName);
        BankImport batch = imports.save(new BankImport(apartmentId, accountId, safeName, hash, mapping, rows, parsed.size(), errors,
                duplicates, actor.userId()));
        return toPreview(batch, parsed, existing);
    }

    @Transactional(readOnly = true)
    public PreviewResponse get(UUID apartmentId, UUID importId) {
        access.require(apartmentId, Permission.RECONCILE);
        BankImport batch = imports.findByApartmentIdAndId(apartmentId, importId).orElseThrow(() -> ApiException.notFound("BANK_IMPORT_NOT_FOUND"));
        List<BankStatementParser.ParsedLine> parsed = BankStatementParser.parse(batch.getRawRows(), batch.getMapping(), batch.getAccountId());
        Set<String> existing = batch.getStatus() == BankImport.Status.COMMITTED ? Set.of() : existingFingerprints(apartmentId, batch.getAccountId(), parsed);
        return toPreview(batch, parsed, existing);
    }

    @Transactional
    public CommitResponse commit(UUID apartmentId, UUID importId) {
        TenantPrincipal actor = access.require(apartmentId, Permission.RECONCILE);
        BankImport batch = imports.lockOne(apartmentId, importId).orElseThrow(() -> ApiException.notFound("BANK_IMPORT_NOT_FOUND"));
        if (batch.getStatus() != BankImport.Status.PREVIEWED) {
            throw ApiException.conflict("IMPORT_ALREADY_COMMITTED", "This statement was already imported");
        }
        // Re-validate from the stored rows; never trust the earlier preview.
        List<BankStatementParser.ParsedLine> parsed = BankStatementParser.parse(batch.getRawRows(), batch.getMapping(), batch.getAccountId());
        if (parsed.stream().anyMatch(l -> !l.valid())) {
            throw ApiException.unprocessable("IMPORT_HAS_ERRORS", "Fix the rows with errors and upload the statement again");
        }
        Set<String> existing = existingFingerprints(apartmentId, batch.getAccountId(), parsed);
        List<BankStatementLine> created = new ArrayList<>();
        for (BankStatementParser.ParsedLine p : parsed) {
            if (!existing.contains(p.fingerprint())) {
                created.add(new BankStatementLine(apartmentId, batch.getId(), batch.getAccountId(), p.lineNo(), p.date(), p.amount(),
                        p.reference(), p.description(), p.fingerprint(), actor.userId()));
            }
        }
        lines.saveAll(created);
        int duplicates = parsed.size() - created.size();
        batch.markCommitted(actor.userId(), clock.instant(), duplicates);
        try {
            imports.saveAndFlush(batch);
        } catch (DataIntegrityViolationException e) {
            // Unique index on committed (account, file hash) or line fingerprints: a concurrent commit won.
            throw ApiException.conflict("DUPLICATE_STATEMENT", "This statement was already imported");
        }
        int[] counts = suggest(apartmentId, batch.getAccountId(), created);
        audit.record(apartmentId, "BANK_STATEMENT_IMPORTED", "BANK_IMPORT", batch.getId(), Map.of(
                "fileName", batch.getFileName(), "inserted", created.size(), "duplicates", duplicates,
                "suggested", counts[0], "ambiguous", counts[1], "unmatched", counts[2]));
        return new CommitResponse(batch.getId(), created.size(), duplicates, counts[0], counts[1], counts[2]);
    }

    // ------------------------------------------------------------------ matching

    /** @return counts of SUGGESTED, AMBIGUOUS, UNMATCHED */
    private int[] suggest(UUID apartmentId, UUID accountId, List<BankStatementLine> newLines) {
        int[] counts = new int[3];
        Set<UUID> taken = new HashSet<>(jdbc.queryForList("""
                SELECT suggested_entry_id FROM bank_statement_lines
                WHERE apartment_id = ? AND account_id = ? AND matching_status = 'SUGGESTED' AND suggested_entry_id IS NOT NULL
                """, UUID.class, apartmentId, accountId));
        for (BankStatementLine line : newLines) {
            List<Candidate> candidates = candidates(apartmentId, line);
            List<Candidate> byRef = candidates.stream().filter(Candidate::referenceMatch).toList();
            Candidate pick = byRef.size() == 1 ? byRef.get(0) : byRef.isEmpty() && candidates.size() == 1 ? candidates.get(0) : null;
            if (pick != null && taken.add(pick.entryId())) {
                line.suggest(BankStatementLine.MatchingStatus.SUGGESTED, pick.entryId());
                counts[0]++;
            } else if (!candidates.isEmpty()) {
                line.suggest(BankStatementLine.MatchingStatus.AMBIGUOUS, null);
                counts[1]++;
            } else {
                counts[2]++;
            }
        }
        lines.saveAll(newLines);
        return counts;
    }

    /** Unmatched cashbook entries on the line's account with the same amount within the date window. */
    private List<Candidate> candidates(UUID apartmentId, BankStatementLine line) {
        String lineText = BankStatementParser.normalize(line.getBankRef()) + "|" + BankStatementParser.normalize(line.getDescription());
        return jdbc.query("""
                SELECT e.id, e.effective_date, e.amount, e.event_kind, e.description,
                       COALESCE(p.reference_normalized, s.external_settlement_id, t.reference) AS ref
                FROM cashbook_entries e
                LEFT JOIN payments p ON e.source_type = 'PAYMENT' AND p.apartment_id = e.apartment_id AND p.id = e.source_id
                LEFT JOIN settlements s ON e.source_type = 'SETTLEMENT' AND s.apartment_id = e.apartment_id AND s.id = e.source_id
                LEFT JOIN account_transfers t ON e.source_type = 'TRANSFER' AND t.apartment_id = e.apartment_id AND t.id = e.source_id
                WHERE e.apartment_id = ? AND e.account_id = ? AND e.amount = ? AND e.event_kind <> 'OPENING_BALANCE'
                  AND e.effective_date BETWEEN ? AND ?
                  AND NOT EXISTS (SELECT 1 FROM reconciliation_matches m WHERE m.apartment_id = e.apartment_id AND m.cashbook_entry_id = e.id)
                ORDER BY ABS(e.effective_date - CAST(? AS date)), e.created_at
                LIMIT 20
                """, (rs, i) -> {
            String ref = rs.getString("ref");
            String norm = BankStatementParser.normalize(ref);
            boolean refMatch = norm.length() >= 4 && lineText.contains(norm);
            return new Candidate(rs.getObject("id", UUID.class), rs.getDate("effective_date").toLocalDate(), rs.getBigDecimal("amount"),
                    rs.getString("event_kind"), rs.getString("description"), ref, refMatch);
        }, apartmentId, line.getAccountId(), line.getAmount(), line.getTxnDate().minusDays(DATE_WINDOW_DAYS),
                line.getTxnDate().plusDays(DATE_WINDOW_DAYS), line.getTxnDate());
    }

    @Transactional(readOnly = true)
    public UnmatchedResponse unmatched(UUID apartmentId, UUID accountId) {
        access.require(apartmentId, Permission.RECONCILE);
        cashbook.requireAccount(apartmentId, accountId);
        List<LineView> open = lines.findByApartmentIdAndAccountIdAndMatchingStatusInOrderByTxnDateAscLineNoAsc(apartmentId, accountId,
                        List.of(BankStatementLine.MatchingStatus.UNMATCHED, BankStatementLine.MatchingStatus.SUGGESTED,
                                BankStatementLine.MatchingStatus.AMBIGUOUS)).stream()
                .limit(500)
                .map(l -> new LineView(l.getId(), l.getAccountId(), l.getLineNo(), l.getTxnDate(), l.getAmount(), l.getBankRef(),
                        l.getDescription(), l.getMatchingStatus(), l.getSuggestedEntryId(), candidates(apartmentId, l)))
                .toList();
        List<EntryView> entries = jdbc.query("""
                SELECT e.id, e.effective_date, e.amount, e.event_kind, e.description FROM cashbook_entries e
                WHERE e.apartment_id = ? AND e.account_id = ? AND e.event_kind <> 'OPENING_BALANCE'
                  AND NOT EXISTS (SELECT 1 FROM reconciliation_matches m WHERE m.apartment_id = e.apartment_id AND m.cashbook_entry_id = e.id)
                ORDER BY e.effective_date DESC, e.created_at DESC LIMIT 200
                """, (rs, i) -> new EntryView(rs.getObject("id", UUID.class), rs.getDate("effective_date").toLocalDate(),
                rs.getBigDecimal("amount"), rs.getString("event_kind"), rs.getString("description")), apartmentId, accountId);
        return new UnmatchedResponse(accountId, open, entries);
    }

    @Transactional
    public MatchResponse confirm(UUID apartmentId, MatchRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.RECONCILE);
        BankStatementLine line = lines.lockOne(apartmentId, req.bankLineId()).orElseThrow(() -> ApiException.notFound("BANK_LINE_NOT_FOUND"));
        if (!line.isOpen()) {
            throw ApiException.conflict("BANK_LINE_CLOSED", "This bank line is already matched or ignored");
        }
        List<UUID> ids = req.cashbookEntryIds().stream().distinct().toList();
        Map<UUID, Map<String, Object>> entries = new LinkedHashMap<>();
        // No row lock needed: cashbook entries are immutable (trigger + insert-only runtime role, ADR-0015) and double
        // matching is prevented by uq_reconciliation_matches_entry; the bank line itself is locked above.
        for (UUID id : ids) {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT id, account_id, amount, event_kind FROM cashbook_entries WHERE apartment_id = ? AND id = ?", apartmentId, id);
            if (rows.isEmpty()) {
                throw ApiException.notFound("CASHBOOK_ENTRY_NOT_FOUND");
            }
            entries.put(id, rows.get(0));
        }
        BigDecimal total = BigDecimal.ZERO.setScale(2);
        for (Map<String, Object> e : entries.values()) {
            if (!line.getAccountId().equals(e.get("account_id"))) {
                throw ApiException.unprocessable("MATCH_ACCOUNT_MISMATCH", "Entries must be on the bank line's account");
            }
            if ("OPENING_BALANCE".equals(e.get("event_kind"))) {
                throw ApiException.unprocessable("MATCH_OPENING_BALANCE", "Opening balances cannot be matched to bank lines");
            }
            total = total.add((BigDecimal) e.get("amount"));
        }
        if (total.compareTo(line.getAmount()) != 0) {
            throw ApiException.unprocessable("MATCH_AMOUNT_MISMATCH",
                    "Selected entries total " + total.toPlainString() + " but the bank line is " + line.getAmount().toPlainString());
        }
        if (matches.existsByApartmentIdAndCashbookEntryIdIn(apartmentId, ids)) {
            throw ApiException.conflict("ENTRY_ALREADY_MATCHED", "A selected cashbook entry is already matched");
        }
        try {
            for (UUID id : ids) {
                matches.save(new ReconciliationMatch(apartmentId, line.getId(), id, (BigDecimal) entries.get(id).get("amount"), actor.userId()));
            }
            line.markMatched();
            lines.saveAndFlush(line);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("ENTRY_ALREADY_MATCHED", "A selected cashbook entry is already matched");
        }
        audit.record(apartmentId, "RECONCILIATION_MATCHED", "BANK_LINE", line.getId(), Map.of(
                "amount", line.getAmount().toPlainString(), "entries", ids.size(), "date", line.getTxnDate().toString()));
        return new MatchResponse(line.getId(), line.getMatchingStatus(), ids);
    }

    @Transactional
    public MatchResponse ignore(UUID apartmentId, UUID lineId, IgnoreRequest req) {
        access.require(apartmentId, Permission.RECONCILE);
        BankStatementLine line = lines.lockOne(apartmentId, lineId).orElseThrow(() -> ApiException.notFound("BANK_LINE_NOT_FOUND"));
        if (!line.isOpen()) {
            throw ApiException.conflict("BANK_LINE_CLOSED", "This bank line is already matched or ignored");
        }
        line.ignore(req.reason().trim());
        lines.saveAndFlush(line);
        audit.record(apartmentId, "BANK_LINE_IGNORED", "BANK_LINE", line.getId(), Map.of(
                "amount", line.getAmount().toPlainString(), "reason", req.reason().trim()));
        return new MatchResponse(line.getId(), line.getMatchingStatus(), List.of());
    }

    // ------------------------------------------------------------------ helpers

    private Set<String> existingFingerprints(UUID apartmentId, UUID accountId, List<BankStatementParser.ParsedLine> parsed) {
        List<String> fps = parsed.stream().filter(BankStatementParser.ParsedLine::valid).map(BankStatementParser.ParsedLine::fingerprint).toList();
        if (fps.isEmpty()) {
            return Set.of();
        }
        return lines.findByApartmentIdAndAccountIdAndFingerprintIn(apartmentId, accountId, fps).stream()
                .map(BankStatementLine::getFingerprint).collect(Collectors.toSet());
    }

    private static PreviewResponse toPreview(BankImport b, List<BankStatementParser.ParsedLine> parsed, Set<String> existing) {
        List<PreviewLine> view = parsed.stream().limit(PREVIEW_LINES).map(l -> new PreviewLine(l.lineNo(), l.date(), l.amount(),
                l.reference(), l.description(),
                !l.valid() ? "ERROR" : existing.contains(l.fingerprint()) ? "DUPLICATE" : "NEW", l.errors())).toList();
        int errors = (int) parsed.stream().filter(l -> !l.valid()).count();
        int dups = b.getStatus() == BankImport.Status.COMMITTED ? b.getDuplicateRows()
                : (int) parsed.stream().filter(l -> l.valid() && existing.contains(l.fingerprint())).count();
        return new PreviewResponse(b.getId(), b.getAccountId(), b.getFileName(), b.getStatus(), parsed.size(), parsed.size() - errors,
                errors, dups, view);
    }

    private static String sanitize(String fileName) {
        String name = fileName == null ? "statement.csv" : fileName.replaceAll("[^A-Za-z0-9._ -]", "_");
        return name.length() > 120 ? name.substring(name.length() - 120) : name;
    }
}
