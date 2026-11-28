package com.mananivaas.common;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.billing.BillingPeriods;
import com.mananivaas.billing.BillingRule;
import com.mananivaas.billing.BillingRuleService;
import com.mananivaas.billing.InvoiceService;
import com.mananivaas.cashbook.CashbookService;
import com.mananivaas.cashbook.FinancialAccount;
import com.mananivaas.payments.GatewayAccountService;
import com.mananivaas.payments.Payment;
import com.mananivaas.payments.PaymentService;
import com.mananivaas.payments.provider.PaymentProviders;

/**
 * Fictional M2 demo figures for the dev seed (spec §3): bank opening ₹65,000, ₹2,500 per flat per month,
 * last month almost fully collected, this month 44 of 50 paid, two payments awaiting confirmation and one
 * advance. Goes through the real services (as the demo admin/treasurer) so numbering, allocation, audit and
 * cashbook rules apply exactly as in production. Called by {@link DemoDataSeeder} inside its transaction.
 */
@Component
@Profile("dev")
public class DemoBillingSeeder {

    private final CashbookService cashbook;
    private final BillingRuleService rules;
    private final InvoiceService invoices;
    private final PaymentService payments;
    private final GatewayAccountService gateways;
    private final PaymentProviders providers;
    private final DemoExpenseSeeder expenseSeeder;
    private final Clock clock;

    public DemoBillingSeeder(CashbookService cashbook, BillingRuleService rules, InvoiceService invoices,
                             PaymentService payments, GatewayAccountService gateways, PaymentProviders providers,
                             DemoExpenseSeeder expenseSeeder, Clock clock) {
        this.expenseSeeder = expenseSeeder;
        this.gateways = gateways;
        this.providers = providers;
        this.cashbook = cashbook;
        this.rules = rules;
        this.invoices = invoices;
        this.payments = payments;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void seed(UUID apartmentId, UUID adminUserId, UUID treasurerUserId, List<UUID> flatIds) {
        LocalDate today = LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
        LocalDate current = BillingPeriods.periodOf(today);
        LocalDate previous = current.minusMonths(1);
        LocalDate opening = previous.minusMonths(1);
        try {
            actAs(adminUserId);
            UUID bank = cashbook.create(apartmentId, new CashbookService.CreateAccountRequest("Society SB account (demo)",
                    FinancialAccount.Type.BANK, "4321", opening, new BigDecimal("65000.00"))).id();
            UUID cash = cashbook.create(apartmentId, new CashbookService.CreateAccountRequest("Office cash box (demo)",
                    FinancialAccount.Type.CASH, null, opening, new BigDecimal("2000.00"))).id();
            if (providers.mock().isPresent()) {
                // M3: online payments through the MOCK gateway only (dev). Captures land in clearing, settle to the bank.
                UUID clearing = cashbook.create(apartmentId, new CashbookService.CreateAccountRequest("Gateway clearing (mock)",
                        FinancialAccount.Type.CLEARING, null, opening, BigDecimal.ZERO.setScale(2))).id();
                gateways.create(apartmentId, new GatewayAccountService.CreateRequest("MOCK", clearing, bank, null));
            }
            rules.create(apartmentId, new BillingRuleService.RuleRequest(BillingRule.Calculation.FIXED, new BigDecimal("2500.00"),
                    null, 10, opening));
            invoices.generate(apartmentId, new InvoiceService.PeriodRequest(previous), "demo-run-" + previous);
            invoices.generate(apartmentId, new InvoiceService.PeriodRequest(current), "demo-run-" + current);

            LocalDate prevPaidOn = previous.plusDays(7);
            LocalDate curPaidOn = today.isBefore(current.plusDays(5)) ? today : current.plusDays(5);
            int ref = 700000;
            // Last month: 47 of 50 paid; the 3 who did not now carry arrears.
            for (int i = 0; i < 47; i++) {
                pay(apartmentId, flatIds.get(i), "2500.00", i % 10 == 0 ? Payment.Method.CASH : Payment.Method.UPI,
                        "DEMO" + ref++, i % 10 == 0 ? cash : bank, prevPaidOn, true);
            }
            // This month: 44 of 50 paid, flat 1 paid three months ahead.
            pay(apartmentId, flatIds.get(0), "7500.00", Payment.Method.BANK_TRANSFER, "DEMO" + ref++, bank, curPaidOn, true);
            for (int i = 1; i < 44; i++) {
                pay(apartmentId, flatIds.get(i), "2500.00", Payment.Method.UPI, "DEMO" + ref++, bank, curPaidOn, true);
            }
            // Two flats reported paying; the treasurer recorded it and an admin still has to confirm.
            actAs(treasurerUserId);
            pay(apartmentId, flatIds.get(44), "2500.00", Payment.Method.UPI, "DEMO" + ref++, bank, curPaidOn, false);
            pay(apartmentId, flatIds.get(45), "5000.00", Payment.Method.CHEQUE, "DEMO" + ref, bank, curPaidOn, false);
            // M4: last month's expenses (₹87,500 incl. 10 tankers) and this month's pending approvals.
            expenseSeeder.seed(apartmentId, adminUserId, treasurerUserId, DemoBillingSeeder::actAs, bank, previous, today);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void pay(UUID apartmentId, UUID flatId, String amount, Payment.Method method, String reference, UUID accountId,
                     LocalDate paidOn, boolean confirm) {
        boolean cashPayment = method == Payment.Method.CASH;
        payments.recordManual(apartmentId, new PaymentService.ManualPaymentRequest(flatId, new BigDecimal(amount), method,
                cashPayment ? null : reference, paidOn, accountId, cashPayment ? "Demo receipt book entry " + reference : null,
                null, confirm), "demo-" + reference);
    }

    private static void actAs(UUID userId) {
        Jwt jwt = Jwt.withTokenValue("demo-seed").header("alg", "none").subject(userId.toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }
}
