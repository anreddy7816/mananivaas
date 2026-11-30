package com.mananivaas.tenancy;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.audit.AuditService;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Society settings")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}/settings")
public class SettingsController {

    public record SettingsResponse(UUID id, String name, String code, String address, String timezone, String defaultLocale,
                                   Apartment.Status status, boolean paymentMakerChecker, boolean expenseMakerChecker,
                                   boolean remindersEnabled, String reminderOffsets, Long version) {
        static SettingsResponse of(Apartment a) {
            return new SettingsResponse(a.getId(), a.getName(), a.getCode(), a.getAddress(), a.getTimezone(),
                    a.getDefaultLocale(), a.getStatus(), a.isPaymentMakerChecker(), a.isExpenseMakerChecker(),
                    a.isRemindersEnabled(), a.getReminderOffsets(), a.getVersion());
        }
    }

    public record SettingsPatch(@Size(min = 2, max = 200) String name, @Size(max = 500) String address,
                                @Pattern(regexp = "en-IN|te-IN") String defaultLocale, Boolean paymentMakerChecker,
                                Boolean expenseMakerChecker, Boolean remindersEnabled,
                                @Pattern(regexp = "^-?[0-9]{1,2}(,-?[0-9]{1,2}){0,5}$") String reminderOffsets,
                                @NotNull Long version) {
    }

    private final ApartmentRepository apartments;
    private final TenantAccess access;
    private final AuditService audit;

    public SettingsController(ApartmentRepository apartments, TenantAccess access, AuditService audit) {
        this.apartments = apartments;
        this.access = access;
        this.audit = audit;
    }

    @Operation(summary = "Get society settings")
    @ApiPermission(Permission.SETTINGS_READ)
    @GetMapping
    @Transactional(readOnly = true)
    public SettingsResponse get(@PathVariable UUID apartmentId) {
        access.require(apartmentId, Permission.SETTINGS_READ);
        return SettingsResponse.of(apartments.findById(apartmentId).orElseThrow(() -> ApiException.notFound("TENANT_NOT_FOUND")));
    }

    @Operation(summary = "Update society settings",
            description = "Only the fields sent are changed. `version` must match the current one (409 `STALE_VERSION`).")
    @ApiPermission(Permission.SETTINGS_WRITE)
    @PatchMapping
    @Transactional
    public SettingsResponse patch(@PathVariable UUID apartmentId, @Valid @RequestBody SettingsPatch req) {
        access.require(apartmentId, Permission.SETTINGS_WRITE);
        Apartment a = apartments.findById(apartmentId).orElseThrow(() -> ApiException.notFound("TENANT_NOT_FOUND"));
        if (!Objects.equals(a.getVersion(), req.version())) {
            throw ApiException.conflict("STALE_VERSION", "The record was changed by someone else; reload and retry");
        }
        Map<String, Object> changes = new LinkedHashMap<>();
        if (req.name() != null && !req.name().trim().equals(a.getName())) {
            changes.put("name", req.name().trim());
            a.setName(req.name().trim());
        }
        if (req.address() != null && !req.address().equals(a.getAddress())) {
            changes.put("address", "changed");
            a.setAddress(req.address());
        }
        if (req.defaultLocale() != null && !req.defaultLocale().equals(a.getDefaultLocale())) {
            changes.put("defaultLocale", req.defaultLocale());
            a.setDefaultLocale(req.defaultLocale());
        }
        if (req.paymentMakerChecker() != null && req.paymentMakerChecker() != a.isPaymentMakerChecker()) {
            changes.put("paymentMakerChecker", req.paymentMakerChecker());
            a.setPaymentMakerChecker(req.paymentMakerChecker());
        }
        if (req.expenseMakerChecker() != null && req.expenseMakerChecker() != a.isExpenseMakerChecker()) {
            changes.put("expenseMakerChecker", req.expenseMakerChecker());
            a.setExpenseMakerChecker(req.expenseMakerChecker());
        }
        if (req.remindersEnabled() != null && req.remindersEnabled() != a.isRemindersEnabled()) {
            changes.put("remindersEnabled", req.remindersEnabled());
            a.setRemindersEnabled(req.remindersEnabled());
        }
        if (req.reminderOffsets() != null && !req.reminderOffsets().equals(a.getReminderOffsets())) {
            changes.put("reminderOffsets", req.reminderOffsets());
            a.setReminderOffsets(req.reminderOffsets());
        }
        if (!changes.isEmpty()) {
            audit.record(apartmentId, "SETTINGS_UPDATED", "APARTMENT", apartmentId, changes);
            apartments.saveAndFlush(a);
        }
        return SettingsResponse.of(a);
    }
}
