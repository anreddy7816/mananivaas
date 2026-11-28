package com.mananivaas.common;

import com.mananivaas.expenses.ExpenseCategory;
import com.mananivaas.expenses.ExpenseCategoryRepository;
import com.mananivaas.expenses.ExpensePayment;
import com.mananivaas.expenses.ExpenseService;
import com.mananivaas.expenses.ExpenseSetupService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fictional M4 demo expenses for the dev seed (spec §3): last month ₹87,500 paid — 10 tankers ×
 * 12,000 L × ₹2,800 = ₹28,000 plus salaries, power and housekeeping — and, this month, one approved
 * unpaid bill and one awaiting approval. Vendor names are invented; no real people.
 */
@Component
class DemoExpenseSeeder {
    private final ExpenseSetupService setup;
    private final ExpenseService expenses;
    private final ExpenseCategoryRepository categories;

    DemoExpenseSeeder(ExpenseSetupService setup, ExpenseService expenses, ExpenseCategoryRepository categories) {
        this.setup = setup;
        this.expenses = expenses;
        this.categories = categories;
    }

    /** {@code actAs} switches the acting user (admin / treasurer) for the services' permission checks. */
    @Transactional(propagation = Propagation.MANDATORY)
    void seed(UUID apartmentId, UUID adminId, UUID treasurerId, Consumer<UUID> actAs, UUID bank, LocalDate previous, LocalDate today) {
        actAs.accept(adminId);
        setup.createDefaultCategories(apartmentId, adminId);
        Map<String, UUID> cat = categories.findByApartmentIdOrderByCode(apartmentId).stream()
                .collect(Collectors.toMap(ExpenseCategory::getCode, ExpenseCategory::getId));
        actAs.accept(treasurerId);
        UUID water = setup.createVendor(apartmentId, new ExpenseSetupService.VendorRequest("Demo Water Suppliers", null, null, null)).id();
        UUID agency = setup.createVendor(apartmentId, new ExpenseSetupService.VendorRequest("Demo Facility Services", null, null, null)).id();

        for (int i = 0; i < 10; i++) {
            paid(apartmentId, adminId, treasurerId, actAs, cat.get("WATER_TANKER"), water, null, previous.plusDays(i * 2), "2800.00",
                    "Water tanker " + (i + 1), 12000, bank);
        }
        paid(apartmentId, adminId, treasurerId, actAs, cat.get("STAFF_SALARY"), agency, null, previous.plusDays(20), "30000.00",
                "Watchman and housekeeping staff salaries", null, bank);
        paid(apartmentId, adminId, treasurerId, actAs, cat.get("ELECTRICITY"), null, "Demo Power Utility", previous.plusDays(21), "18000.00",
                "Common area electricity", null, bank);
        paid(apartmentId, adminId, treasurerId, actAs, cat.get("HOUSEKEEPING"), agency, null, previous.plusDays(22), "11500.00",
                "Housekeeping supplies and service", null, bank);

        // This month: one approved but unpaid (an unpaid commitment) and one waiting for the administrator.
        actAs.accept(treasurerId);
        UUID lift = expenses.create(apartmentId, request(cat.get("LIFT"), agency, null, today, "6500.00", "Lift annual maintenance", null)).id();
        expenses.submit(apartmentId, lift);
        actAs.accept(adminId);
        expenses.approve(apartmentId, lift);
        actAs.accept(treasurerId);
        UUID repair = expenses.create(apartmentId, request(cat.get("REPAIRS"), null, "Demo Plumbing Works", today, "1800.00",
                "Terrace pipe repair", null)).id();
        expenses.submit(apartmentId, repair);
    }

    private void paid(UUID apartmentId, UUID adminId, UUID treasurerId, Consumer<UUID> actAs, UUID category, UUID vendor, String payee,
                      LocalDate date, String amount, String description, Integer litres, UUID bank) {
        actAs.accept(treasurerId);
        UUID id = expenses.create(apartmentId, request(category, vendor, payee, date, amount, description, litres)).id();
        expenses.submit(apartmentId, id);
        actAs.accept(adminId);
        expenses.approve(apartmentId, id);
        actAs.accept(treasurerId);
        expenses.pay(apartmentId, id, new ExpenseService.PayRequest(bank, null, date.plusDays(1), ExpensePayment.Method.BANK_TRANSFER,
                "DEMOUTR" + id.toString().substring(0, 8)), "demo-exp-" + id);
    }

    private static ExpenseService.ExpenseRequest request(UUID category, UUID vendor, String payee, LocalDate date, String amount,
                                                         String description, Integer litres) {
        return new ExpenseService.ExpenseRequest(category, vendor, payee, date, new BigDecimal(amount), description, null,
                litres == null ? null : new ExpenseService.TankerInput(litres, null, null), null);
    }
}
