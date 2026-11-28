package com.mananivaas.cashbook;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.money.Money;
import com.mananivaas.common.sequence.DocumentNumbers;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Accounts and the append-only cashbook. Cash and bank are tracked per account; balances are the
 * sum of entries, never derived from invoice totals (spec §5).
 */
@Service
public class CashbookService {

    public record CreateAccountRequest(@NotBlank @Size(max = 100) String name, @NotNull FinancialAccount.Type type,
                                       @Pattern(regexp = "^[0-9]{4}$") String accountLast4,
                                       @NotNull LocalDate openingDate, @NotNull BigDecimal openingBalance) {
    }

    public record AccountResponse(UUID id, String name, FinancialAccount.Type type, String maskedDetails,
                                  LocalDate openingDate, BigDecimal openingBalance, BigDecimal balance, boolean active) {
    }

    public record TransferRequest(@NotNull UUID fromAccountId, @NotNull UUID toAccountId, @NotNull BigDecimal amount,
                                  @NotNull LocalDate transferDate, @Size(max = 100) String reference) {
    }

    public record TransferResponse(UUID id, String number, UUID fromAccountId, UUID toAccountId, BigDecimal amount,
                                   LocalDate transferDate, String reference) {
    }

    public record EntryResponse(UUID id, UUID accountId, CashbookEntry.SourceType sourceType, UUID sourceId,
                                CashbookEntry.Kind eventKind, BigDecimal amount, LocalDate effectiveDate, UUID reversalOf,
                                String description) {
    }

    private final FinancialAccountRepository accounts;
    private final CashbookEntryRepository entries;
    private final AccountTransferRepository transfers;
    private final DocumentNumbers numbers;
    private final TenantAccess access;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final com.mananivaas.common.PeriodLocks periodLocks;

    public CashbookService(FinancialAccountRepository accounts, CashbookEntryRepository entries, AccountTransferRepository transfers,
                           DocumentNumbers numbers, TenantAccess access, AuditService audit, JdbcTemplate jdbc, Clock clock,
                           com.mananivaas.common.PeriodLocks periodLocks) {
        this.periodLocks = periodLocks;
        this.accounts = accounts;
        this.entries = entries;
        this.transfers = transfers;
        this.numbers = numbers;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> list(UUID apartmentId) {
        access.require(apartmentId, Permission.ACCOUNTS_READ);
        Map<UUID, BigDecimal> balances = balances(apartmentId);
        return accounts.findByApartmentIdOrderByName(apartmentId).stream()
                .map(a -> toResponse(a, balances.getOrDefault(a.getId(), Money.ZERO))).toList();
    }

    @Transactional
    public AccountResponse create(UUID apartmentId, CreateAccountRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.ACCOUNTS_WRITE);
        BigDecimal opening = Money.of(req.openingBalance(), "openingBalance");
        if (opening.signum() < 0) {
            throw ApiException.badRequest("AMOUNT_NEGATIVE", "Opening balance cannot be negative");
        }
        if (req.openingDate().isAfter(today())) {
            throw ApiException.unprocessable("DATE_IN_FUTURE", "Opening date cannot be in the future");
        }
        periodLocks.requireOpen(apartmentId, req.openingDate());
        String name = req.name().trim();
        if (accounts.existsByApartmentIdAndName(apartmentId, name)) {
            throw ApiException.conflict("ACCOUNT_EXISTS", "An account with this name already exists");
        }
        String masked = req.accountLast4() == null ? null : "XXXX" + req.accountLast4();
        FinancialAccount a = accounts.save(new FinancialAccount(apartmentId, name, req.type(), masked, req.openingDate(), opening,
                actor.userId()));
        // Opening balance is a baseline entry (kind OPENING_BALANCE), excluded from income in statements.
        entries.save(new CashbookEntry(apartmentId, a.getId(), CashbookEntry.SourceType.ACCOUNT_OPENING, a.getId(),
                CashbookEntry.Kind.OPENING_BALANCE, opening, req.openingDate(), null, "Opening balance", actor.userId()));
        audit.record(apartmentId, "ACCOUNT_CREATED", "FINANCIAL_ACCOUNT", a.getId(), Map.of(
                "name", name, "type", req.type().name(), "openingBalance", opening.toPlainString(), "openingDate", req.openingDate().toString()));
        return toResponse(a, opening);
    }

    @Transactional
    public TransferResponse transfer(UUID apartmentId, TransferRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.ACCOUNT_TRANSFER);
        BigDecimal amount = Money.positive(req.amount(), "amount");
        if (req.fromAccountId().equals(req.toAccountId())) {
            throw ApiException.unprocessable("SAME_ACCOUNT", "Choose two different accounts");
        }
        if (req.transferDate().isAfter(today())) {
            throw ApiException.unprocessable("DATE_IN_FUTURE", "Transfer date cannot be in the future");
        }
        periodLocks.requireOpen(apartmentId, req.transferDate());
        FinancialAccount from = requireAccount(apartmentId, req.fromAccountId());
        FinancialAccount to = requireAccount(apartmentId, req.toAccountId());
        lockAccounts(apartmentId);
        BigDecimal available = balance(apartmentId, from.getId());
        if (available.compareTo(amount) < 0) {
            throw ApiException.unprocessable("INSUFFICIENT_BALANCE", "The source account balance is lower than the transfer amount");
        }
        AccountTransfer t = transfers.save(new AccountTransfer(apartmentId, numbers.next(apartmentId, DocumentNumbers.Kind.TRANSFER),
                from.getId(), to.getId(), amount, req.transferDate(), trimToNull(req.reference()), actor.userId()));
        entries.save(new CashbookEntry(apartmentId, from.getId(), CashbookEntry.SourceType.TRANSFER, t.getId(),
                CashbookEntry.Kind.TRANSFER_OUT, amount.negate(), req.transferDate(), null, "Transfer " + t.getNumber(), actor.userId()));
        entries.save(new CashbookEntry(apartmentId, to.getId(), CashbookEntry.SourceType.TRANSFER, t.getId(),
                CashbookEntry.Kind.TRANSFER_IN, amount, req.transferDate(), null, "Transfer " + t.getNumber(), actor.userId()));
        audit.record(apartmentId, "ACCOUNT_TRANSFER", "ACCOUNT_TRANSFER", t.getId(), Map.of(
                "from", from.getName(), "to", to.getName(), "amount", amount.toPlainString()));
        return new TransferResponse(t.getId(), t.getNumber(), t.getFromAccountId(), t.getToAccountId(), t.getAmount(),
                t.getTransferDate(), t.getReference());
    }

    @Transactional(readOnly = true)
    public PageResponse<EntryResponse> entries(UUID apartmentId, UUID accountId, Integer page, Integer size) {
        access.require(apartmentId, Permission.ACCOUNTS_READ);
        requireAccount(apartmentId, accountId);
        var pageable = Paging.of(page, size, null, Map.of(),
                Sort.by(Sort.Order.desc("effectiveDate"), Sort.Order.desc("createdAt")));
        return PageResponse.of(entries.findByApartmentIdAndAccountId(apartmentId, accountId, pageable), e -> new EntryResponse(
                e.getId(), e.getAccountId(), e.getSourceType(), e.getSourceId(), e.getEventKind(), e.getAmount(),
                e.getEffectiveDate(), e.getReversalOf(), e.getDescription()));
    }

    // ---- used by the payments module, inside its transaction ----

    @Transactional(propagation = Propagation.MANDATORY)
    public FinancialAccount requireAccount(UUID apartmentId, UUID accountId) {
        return accounts.findByApartmentIdAndId(apartmentId, accountId)
                .orElseThrow(() -> ApiException.notFound("ACCOUNT_NOT_FOUND"));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public CashbookEntry recordReceipt(UUID apartmentId, UUID accountId, UUID paymentId, BigDecimal amount, LocalDate date,
                                       String description, UUID actorId) {
        return entries.save(new CashbookEntry(apartmentId, accountId, CashbookEntry.SourceType.PAYMENT, paymentId,
                CashbookEntry.Kind.RECEIPT, amount, date, null, description, actorId));
    }

    /** Appends an equal and opposite entry for every receipt of the payment. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reverseReceipt(UUID apartmentId, UUID paymentId, LocalDate date, String description, UUID actorId) {
        List<CashbookEntry> receipts = entries.findByApartmentIdAndSourceTypeAndSourceId(apartmentId, CashbookEntry.SourceType.PAYMENT, paymentId)
                .stream().filter(e -> e.getEventKind() == CashbookEntry.Kind.RECEIPT).toList();
        for (CashbookEntry r : receipts) {
            entries.save(new CashbookEntry(apartmentId, r.getAccountId(), CashbookEntry.SourceType.PAYMENT, paymentId,
                    CashbookEntry.Kind.RECEIPT_REVERSAL, r.getAmount().negate(), date, r.getId(), description, actorId));
        }
    }

    /** Money leaving an account for a processed refund / chargeback ({@code amount} positive; stored negative). */
    @Transactional(propagation = Propagation.MANDATORY)
    public CashbookEntry recordRefund(UUID apartmentId, UUID accountId, UUID reversalId, CashbookEntry.Kind kind, BigDecimal amount,
                                      LocalDate date, String description, UUID actorId) {
        if (kind != CashbookEntry.Kind.REFUND && kind != CashbookEntry.Kind.CHARGEBACK) {
            throw new IllegalArgumentException("Not a refund kind: " + kind);
        }
        return entries.save(new CashbookEntry(apartmentId, accountId, CashbookEntry.SourceType.REVERSAL, reversalId, kind,
                amount.negate(), date, null, description, actorId));
    }

    /**
     * A provider payout: the fee is an actual expense on the clearing account, and the net moves from
     * clearing to bank as an internal movement (not income). Captures were already counted as receipts.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSettlement(UUID apartmentId, UUID settlementId, UUID clearingAccountId, UUID bankAccountId, BigDecimal fees,
                                 BigDecimal net, LocalDate date, String description) {
        if (fees.signum() > 0) {
            entries.save(new CashbookEntry(apartmentId, clearingAccountId, CashbookEntry.SourceType.SETTLEMENT, settlementId,
                    CashbookEntry.Kind.GATEWAY_FEE, fees.negate(), date, null, "Gateway fee " + description, null));
        }
        if (net.signum() != 0) {
            entries.save(new CashbookEntry(apartmentId, clearingAccountId, CashbookEntry.SourceType.SETTLEMENT, settlementId,
                    CashbookEntry.Kind.SETTLEMENT_OUT, net.negate(), date, null, "Settlement " + description, null));
            entries.save(new CashbookEntry(apartmentId, bankAccountId, CashbookEntry.SourceType.SETTLEMENT, settlementId,
                    CashbookEntry.Kind.SETTLEMENT_IN, net, date, null, "Settlement " + description, null));
        }
    }

    /**
     * Money paid out for an expense ({@code amount} positive; stored negative). Serialized per society with
     * the account lock and refused if the account would go below zero.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public CashbookEntry recordExpensePayment(UUID apartmentId, UUID accountId, UUID expensePaymentId, BigDecimal amount, LocalDate date,
                                              String description, UUID actorId) {
        lockAccounts(apartmentId);
        if (balance(apartmentId, accountId).compareTo(amount) < 0) {
            throw ApiException.unprocessable("INSUFFICIENT_BALANCE", "The account balance is lower than the payment amount");
        }
        return entries.save(new CashbookEntry(apartmentId, accountId, CashbookEntry.SourceType.EXPENSE_PAYMENT, expensePaymentId,
                CashbookEntry.Kind.EXPENSE_PAYMENT, amount.negate(), date, null, description, actorId));
    }

    /** Equal and opposite entry for a reversed expense payment. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reverseExpensePayment(UUID apartmentId, UUID expensePaymentId, LocalDate date, String description, UUID actorId) {
        for (CashbookEntry e : entries.findByApartmentIdAndSourceTypeAndSourceId(apartmentId, CashbookEntry.SourceType.EXPENSE_PAYMENT,
                expensePaymentId)) {
            if (e.getEventKind() == CashbookEntry.Kind.EXPENSE_PAYMENT) {
                entries.save(new CashbookEntry(apartmentId, e.getAccountId(), CashbookEntry.SourceType.EXPENSE_PAYMENT, expensePaymentId,
                        CashbookEntry.Kind.EXPENSE_PAYMENT_REVERSAL, e.getAmount().negate(), date, e.getId(), description, actorId));
            }
        }
    }

    public Map<UUID, BigDecimal> balances(UUID apartmentId) {
        Map<UUID, BigDecimal> out = new HashMap<>();
        jdbc.query("SELECT account_id, SUM(amount) AS bal FROM cashbook_entries WHERE apartment_id = ? GROUP BY account_id",
                rs -> {
                    out.put(rs.getObject("account_id", UUID.class), rs.getBigDecimal("bal"));
                }, apartmentId);
        return out;
    }

    private BigDecimal balance(UUID apartmentId, UUID accountId) {
        BigDecimal b = jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM cashbook_entries WHERE apartment_id = ? AND account_id = ?",
                BigDecimal.class, apartmentId, accountId);
        return b == null ? Money.ZERO : b;
    }

    /** Serializes balance-checked movements per society. */
    private void lockAccounts(UUID apartmentId) {
        jdbc.queryForList("SELECT id FROM financial_accounts WHERE apartment_id = ? FOR UPDATE", apartmentId);
    }

    private static AccountResponse toResponse(FinancialAccount a, BigDecimal balance) {
        return new AccountResponse(a.getId(), a.getName(), a.getType(), a.getMaskedDetails(), a.getOpeningDate(),
                a.getOpeningBalance(), balance.setScale(2), a.isActive());
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
