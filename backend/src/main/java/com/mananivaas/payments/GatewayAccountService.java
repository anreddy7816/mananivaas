package com.mananivaas.payments;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.cashbook.CashbookService;
import com.mananivaas.cashbook.FinancialAccount;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.payments.provider.MockPaymentProvider;
import com.mananivaas.payments.provider.PaymentProviders;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Links a society to a provider merchant account. Only the mock provider can be linked until a real
 * provider is approved; a real link would stay PENDING_VERIFICATION until KYC and direct settlement to
 * the society's own bank account are verified (spec §7). Money is never pooled.
 */
@Service
public class GatewayAccountService {

    public record CreateRequest(@NotBlank String provider, @NotNull UUID clearingAccountId, @NotNull UUID settlementAccountId) {
    }

    public record GatewayAccountView(UUID id, String provider, String merchantRef, GatewayAccount.Status status,
                                     UUID clearingAccountId, UUID settlementAccountId, Instant createdAt) {
    }

    public record Availability(boolean onlinePaymentsEnabled, String provider) {
    }

    private final GatewayAccountRepository gateways;
    private final CashbookService cashbook;
    private final PaymentProviders providers;
    private final TenantAccess access;
    private final AuditService audit;

    public GatewayAccountService(GatewayAccountRepository gateways, CashbookService cashbook, PaymentProviders providers,
                                 TenantAccess access, AuditService audit) {
        this.gateways = gateways;
        this.cashbook = cashbook;
        this.providers = providers;
        this.access = access;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<GatewayAccountView> list(UUID apartmentId) {
        access.require(apartmentId, Permission.RECONCILE);
        return gateways.findByApartmentIdOrderByCreatedAt(apartmentId).stream().map(GatewayAccountService::view).toList();
    }

    /** Whether residents can pay online; reveals no merchant details. */
    @Transactional(readOnly = true)
    public Availability availability(UUID apartmentId) {
        access.require(apartmentId, Permission.BILLING_READ_OWN);
        return gateways.findByApartmentIdOrderByCreatedAt(apartmentId).stream()
                .filter(g -> g.getStatus() == GatewayAccount.Status.ACTIVE && providers.find(g.getProvider()).isPresent())
                .findFirst().map(g -> new Availability(true, g.getProvider())).orElse(new Availability(false, null));
    }

    @Transactional
    public GatewayAccountView create(UUID apartmentId, CreateRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.GATEWAY_CONFIGURE);
        String provider = req.provider().trim().toUpperCase(Locale.ROOT);
        if (!MockPaymentProvider.CODE.equals(provider) || providers.find(provider).isEmpty()) {
            throw ApiException.unprocessable("PROVIDER_NOT_APPROVED",
                    "Only the mock provider is available until a real provider is approved by the owner");
        }
        FinancialAccount clearing = cashbook.requireAccount(apartmentId, req.clearingAccountId());
        FinancialAccount settlement = cashbook.requireAccount(apartmentId, req.settlementAccountId());
        if (clearing.getType() != FinancialAccount.Type.CLEARING) {
            throw ApiException.unprocessable("CLEARING_ACCOUNT_REQUIRED", "Captures must go to a CLEARING account");
        }
        if (settlement.getType() != FinancialAccount.Type.BANK) {
            throw ApiException.unprocessable("BANK_ACCOUNT_REQUIRED", "Settlements must go to the society's BANK account");
        }
        if (gateways.findByApartmentIdAndProviderAndStatus(apartmentId, provider, GatewayAccount.Status.ACTIVE).isPresent()) {
            throw ApiException.conflict("GATEWAY_ALREADY_ACTIVE", "An active link to this provider already exists");
        }
        GatewayAccount g = gateways.save(new GatewayAccount(apartmentId, provider, MockPaymentProvider.newMerchantRef(),
                GatewayAccount.Status.ACTIVE, clearing.getId(), settlement.getId(), actor.userId()));
        audit.record(apartmentId, "GATEWAY_ACCOUNT_LINKED", "GATEWAY_ACCOUNT", g.getId(), Map.of(
                "provider", provider, "merchantRef", g.getMerchantRef(), "clearingAccount", clearing.getName(),
                "settlementAccount", settlement.getName()));
        return view(g);
    }

    @Transactional
    public GatewayAccountView suspend(UUID apartmentId, UUID id) {
        access.require(apartmentId, Permission.GATEWAY_CONFIGURE);
        GatewayAccount g = gateways.findByApartmentIdAndId(apartmentId, id).orElseThrow(() -> ApiException.notFound("GATEWAY_ACCOUNT_NOT_FOUND"));
        if (g.getStatus() != GatewayAccount.Status.SUSPENDED) {
            g.setStatus(GatewayAccount.Status.SUSPENDED);
            audit.record(apartmentId, "GATEWAY_ACCOUNT_SUSPENDED", "GATEWAY_ACCOUNT", g.getId(), Map.of("provider", g.getProvider()));
            gateways.saveAndFlush(g);
        }
        return view(g);
    }

    private static GatewayAccountView view(GatewayAccount g) {
        return new GatewayAccountView(g.getId(), g.getProvider(), g.getMerchantRef(), g.getStatus(), g.getClearingAccountId(),
                g.getSettlementAccountId(), g.getCreatedAt());
    }
}
