package com.mananivaas.billing;

import java.math.BigDecimal;
import java.sql.Array;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.tenancy.FlatScope;

/**
 * Per-flat dues: current-period amount, arrears (older periods and migrated arrears), oldest unpaid
 * due date and age, and unallocated advance credit from confirmed payments. Residents see only
 * their own flats; nobody else's balance or name is exposed to them (spec §2).
 */
@Service
public class DuesService {

    public enum DueStatus { PAID, CREDIT, DUE, OVERDUE }

    public record DueRow(UUID flatId, String flatLabel, String responsibleName, BigDecimal currentDue, BigDecimal arrears,
                         BigDecimal outstanding, BigDecimal advanceCredit, LocalDate oldestDueDate, Integer ageDays,
                         DueStatus status) {
    }

    public record DuesResponse(LocalDate currentPeriod, BigDecimal totalOutstanding, long flatsWithDues, long overdueFlats,
                               PageResponse<DueRow> page) {
    }

    private final TenantAccess access;
    private final FlatScope flatScope;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public DuesService(TenantAccess access, FlatScope flatScope, JdbcTemplate jdbc, Clock clock) {
        this.access = access;
        this.flatScope = flatScope;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public DuesResponse dues(UUID apartmentId, String q, DueStatus status, Integer page, Integer size) {
        TenantPrincipal p = access.require(apartmentId, Permission.BILLING_READ_OWN);
        var pageable = Paging.of(page, size, null, java.util.Map.of(), org.springframework.data.domain.Sort.unsorted());
        LocalDate today = LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
        LocalDate period = BillingPeriods.periodOf(today);
        List<UUID> own = flatScope.restriction(p);
        if (own != null && own.isEmpty()) {
            return new DuesResponse(period, BigDecimal.ZERO.setScale(2), 0, 0, new PageResponse<>(List.of(), 0, pageable.getPageSize(), 0, 0));
        }
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase(Locale.ROOT) + "%";

        // One aggregated row per active flat; filters and paging happen in SQL.
        String base = """
                WITH inv AS (
                    SELECT flat_id,
                           SUM(total + adjustments_total - paid_total) AS outstanding,
                           SUM(CASE WHEN type = 'MAINTENANCE' AND period = ? THEN total + adjustments_total - paid_total ELSE 0 END) AS current_due,
                           MIN(due_date) FILTER (WHERE total + adjustments_total - paid_total > 0) AS oldest_due
                    FROM invoices WHERE apartment_id = ? GROUP BY flat_id
                ), credit AS (
                    SELECT flat_id, SUM(unallocated_amount) AS advance FROM payments
                    WHERE apartment_id = ? AND status = 'CONFIRMED' GROUP BY flat_id
                ), resp AS (
                    SELECT DISTINCT ON (fm.flat_id) fm.flat_id, u.full_name FROM flat_members fm
                    JOIN memberships m ON m.apartment_id = fm.apartment_id AND m.id = fm.membership_id
                    JOIN users u ON u.id = m.user_id
                    WHERE fm.apartment_id = ? AND fm.billing_responsible AND fm.start_date <= ? AND (fm.end_date IS NULL OR fm.end_date >= ?)
                    ORDER BY fm.flat_id, fm.start_date DESC
                ), rows AS (
                    SELECT f.id AS flat_id,
                           CASE WHEN b.code IS NULL THEN f.flat_code ELSE b.code || '-' || f.flat_code END AS label,
                           resp.full_name,
                           COALESCE(inv.current_due, 0) AS current_due,
                           COALESCE(inv.outstanding, 0) - COALESCE(inv.current_due, 0) AS arrears,
                           COALESCE(inv.outstanding, 0) AS outstanding,
                           COALESCE(credit.advance, 0) AS advance,
                           inv.oldest_due,
                           CASE WHEN COALESCE(inv.outstanding, 0) > 0 AND inv.oldest_due < ? THEN 'OVERDUE'
                                WHEN COALESCE(inv.outstanding, 0) > 0 THEN 'DUE'
                                WHEN COALESCE(credit.advance, 0) > 0 THEN 'CREDIT'
                                ELSE 'PAID' END AS status
                    FROM flats f
                    LEFT JOIN blocks b ON b.apartment_id = f.apartment_id AND b.id = f.block_id
                    LEFT JOIN inv ON inv.flat_id = f.id
                    LEFT JOIN credit ON credit.flat_id = f.id
                    LEFT JOIN resp ON resp.flat_id = f.id
                    WHERE f.apartment_id = ? AND f.active AND (CAST(? AS uuid[]) IS NULL OR f.id = ANY (CAST(? AS uuid[])))
                )
                """;
        String filter = " WHERE (CAST(? AS text) IS NULL OR lower(label) LIKE CAST(? AS text)) AND (CAST(? AS text) IS NULL OR status = CAST(? AS text)) ";

        Object[] totals = jdbc.query(con -> {
            var ps = con.prepareStatement(base + """
                    SELECT COALESCE(SUM(outstanding), 0) AS total, COUNT(*) FILTER (WHERE outstanding > 0) AS with_dues,
                           COUNT(*) FILTER (WHERE status = 'OVERDUE') AS overdue, COUNT(*) FILTER (WHERE TRUE) AS n
                    FROM rows""" + filter);
            int i = bindBase(con, ps, period, apartmentId, today, own);
            bindFilter(ps, i, like, status);
            return ps;
        }, rs -> {
            rs.next();
            return new Object[] {rs.getBigDecimal("total"), rs.getLong("with_dues"), rs.getLong("overdue"), rs.getLong("n")};
        });

        List<DueRow> items = new ArrayList<>();
        jdbc.query(con -> {
            var ps = con.prepareStatement(base + "SELECT * FROM rows" + filter + " ORDER BY label LIMIT ? OFFSET ?");
            int i = bindBase(con, ps, period, apartmentId, today, own);
            i = bindFilter(ps, i, like, status);
            ps.setInt(i++, pageable.getPageSize());
            ps.setLong(i, pageable.getOffset());
            return ps;
        }, rs -> {
            LocalDate oldest = rs.getDate("oldest_due") == null ? null : rs.getDate("oldest_due").toLocalDate();
            BigDecimal outstanding = rs.getBigDecimal("outstanding").setScale(2);
            Integer age = oldest == null || outstanding.signum() == 0 ? null : (int) Math.max(0, ChronoUnit.DAYS.between(oldest, today));
            items.add(new DueRow(rs.getObject("flat_id", UUID.class), rs.getString("label"),
                    p.residentOnly() ? null : rs.getString("full_name"),
                    rs.getBigDecimal("current_due").setScale(2), rs.getBigDecimal("arrears").setScale(2), outstanding,
                    rs.getBigDecimal("advance").setScale(2), outstanding.signum() == 0 ? null : oldest, age,
                    DueStatus.valueOf(rs.getString("status"))));
        });
        long n = (long) totals[3];
        return new DuesResponse(period, ((BigDecimal) totals[0]).setScale(2), (long) totals[1], (long) totals[2],
                new PageResponse<>(items, pageable.getPageNumber(), pageable.getPageSize(), n,
                        (int) Math.ceil((double) n / pageable.getPageSize())));
    }

    private static int bindBase(java.sql.Connection con, java.sql.PreparedStatement ps, LocalDate period, UUID apartmentId,
                                LocalDate today, List<UUID> own) throws java.sql.SQLException {
        int i = 1;
        ps.setObject(i++, period);
        ps.setObject(i++, apartmentId);
        ps.setObject(i++, apartmentId);
        ps.setObject(i++, apartmentId);
        ps.setObject(i++, today);
        ps.setObject(i++, today);
        ps.setObject(i++, today);
        ps.setObject(i++, apartmentId);
        Array arr = own == null ? null : con.createArrayOf("uuid", own.toArray());
        if (arr == null) {
            ps.setNull(i++, java.sql.Types.ARRAY);
            ps.setNull(i++, java.sql.Types.ARRAY);
        } else {
            ps.setArray(i++, arr);
            ps.setArray(i++, arr);
        }
        return i;
    }

    private static int bindFilter(java.sql.PreparedStatement ps, int i, String like, DueStatus status) throws java.sql.SQLException {
        ps.setString(i++, like);
        ps.setString(i++, like);
        String s = status == null ? null : status.name();
        ps.setString(i++, s);
        ps.setString(i++, s);
        return i;
    }
}
