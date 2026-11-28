package com.mananivaas.expenses;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;

/**
 * Screen 6 (/water): tanker count, litres, total cost and the weighted price per litre (total cost /
 * total litres, not an average of unit prices), plus the delivery log. Only approved tanker expenses
 * count, so drafts never inflate the figures; the cost is the same money already in expenses (no
 * double counting). Residents see the same aggregates and log without internal notes.
 */
@Service
public class WaterService {

    public record Summary(LocalDate from, LocalDate to, long tankers, long litres, BigDecimal totalCost, BigDecimal pricePerLitre,
                          List<SupplierLine> suppliers) {
    }

    public record SupplierLine(UUID vendorId, String vendorName, long tankers, long litres, BigDecimal totalCost, BigDecimal pricePerLitre) {
    }

    public record Delivery(UUID expenseId, String expenseNumber, LocalDate deliveryDate, String vendorName, int litres,
                           BigDecimal amount, BigDecimal pricePerLitre, String vehicleRef, Expense.Status status) {
    }

    private static final String APPROVED = "('APPROVED', 'PARTIALLY_PAID', 'PAID')";

    private final TenantAccess access;
    private final JdbcTemplate jdbc;

    public WaterService(TenantAccess access, JdbcTemplate jdbc) {
        this.access = access;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Summary summary(UUID apartmentId, LocalDate from, LocalDate to) {
        access.require(apartmentId, Permission.WATER_READ);
        requireRange(from, to);
        return summaryUnchecked(apartmentId, from, to);
    }

    /** For statements (caller already authorized). */
    public Summary summaryUnchecked(UUID apartmentId, LocalDate from, LocalDate to) {
        List<SupplierLine> suppliers = jdbc.query("""
                SELECT v.id, v.name, COUNT(*) AS n, COALESCE(SUM(t.litres), 0) AS litres, COALESCE(SUM(e.amount), 0) AS cost
                FROM tanker_deliveries t
                JOIN expenses e ON e.apartment_id = t.apartment_id AND e.id = t.expense_id
                JOIN vendors v ON v.apartment_id = t.apartment_id AND v.id = t.vendor_id
                WHERE t.apartment_id = ? AND t.delivery_date BETWEEN ? AND ? AND e.status IN """ + APPROVED + """

                GROUP BY v.id, v.name ORDER BY v.name
                """, (rs, i) -> new SupplierLine(rs.getObject("id", UUID.class), rs.getString("name"), rs.getLong("n"), rs.getLong("litres"),
                rs.getBigDecimal("cost").setScale(2), ExpenseService.perLitre(rs.getBigDecimal("cost"), rs.getLong("litres"))),
                apartmentId, from, to);
        long tankers = suppliers.stream().mapToLong(SupplierLine::tankers).sum();
        long litres = suppliers.stream().mapToLong(SupplierLine::litres).sum();
        BigDecimal cost = suppliers.stream().map(SupplierLine::totalCost).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        return new Summary(from, to, tankers, litres, cost, ExpenseService.perLitre(cost, litres), suppliers);
    }

    @Transactional(readOnly = true)
    public List<Delivery> deliveries(UUID apartmentId, LocalDate from, LocalDate to) {
        TenantPrincipal p = access.require(apartmentId, Permission.WATER_READ);
        requireRange(from, to);
        boolean staff = p.can(Permission.EXPENSE_READ);
        return jdbc.query("""
                SELECT e.id, e.number, t.delivery_date, v.name, t.litres, e.amount, t.vehicle_ref, e.status
                FROM tanker_deliveries t
                JOIN expenses e ON e.apartment_id = t.apartment_id AND e.id = t.expense_id
                JOIN vendors v ON v.apartment_id = t.apartment_id AND v.id = t.vendor_id
                WHERE t.apartment_id = ? AND t.delivery_date BETWEEN ? AND ?
                  AND (? OR e.status IN """ + APPROVED + """
                )
                ORDER BY t.delivery_date DESC, e.number DESC LIMIT 500
                """, (rs, i) -> new Delivery(rs.getObject("id", UUID.class), rs.getString("number"), rs.getDate("delivery_date").toLocalDate(),
                rs.getString("name"), rs.getInt("litres"), rs.getBigDecimal("amount"),
                ExpenseService.perLitre(rs.getBigDecimal("amount"), rs.getInt("litres")), staff ? rs.getString("vehicle_ref") : null,
                Expense.Status.valueOf(rs.getString("status"))), apartmentId, from, to, staff);
    }

    private static void requireRange(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from) || from.plusYears(2).isBefore(to)) {
            throw ApiException.badRequest("INVALID_RANGE", "Give a date range of at most two years");
        }
    }
}
