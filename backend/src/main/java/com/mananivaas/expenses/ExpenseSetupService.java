package com.mananivaas.expenses;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Vendors (treasurer/admin) and bilingual expense categories (admin configuration). */
@Service
public class ExpenseSetupService {

    /** Defaults for a new society; labels in Telugu need native review (spec §9). */
    static final List<String[]> DEFAULT_CATEGORIES = List.of(
            new String[]{"WATER_TANKER", "Water tanker", "నీటి ట్యాంకర్", "true"},
            new String[]{"ELECTRICITY", "Electricity (common areas)", "విద్యుత్ (ఉమ్మడి ప్రాంతాలు)", "false"},
            new String[]{"STAFF_SALARY", "Staff salaries", "సిబ్బంది జీతాలు", "false"},
            new String[]{"HOUSEKEEPING", "Housekeeping", "శుభ్రత", "false"},
            new String[]{"SECURITY", "Security", "భద్రత", "false"},
            new String[]{"LIFT", "Lift maintenance", "లిఫ్ట్ నిర్వహణ", "false"},
            new String[]{"REPAIRS", "Repairs and maintenance", "మరమ్మతులు మరియు నిర్వహణ", "false"},
            new String[]{"BANK_CHARGES", "Bank charges", "బ్యాంక్ ఛార్జీలు", "false"},
            new String[]{"OTHER", "Other", "ఇతర", "false"});

    public record VendorRequest(@NotBlank @Size(max = 150) String name, @Size(max = 150) String contact, Boolean active, Long version) {
    }

    public record VendorView(UUID id, String name, String contact, boolean active, Long version) {
    }

    public record CategoryRequest(@Pattern(regexp = "^[A-Z][A-Z0-9_]{1,29}$") String code, @NotBlank @Size(max = 100) String labelEn,
                                  @NotBlank @Size(max = 100) String labelTe, boolean water, Boolean active, Long version) {
    }

    public record CategoryView(UUID id, String code, String labelEn, String labelTe, boolean water, boolean active, Long version) {
    }

    private final VendorRepository vendors;
    private final ExpenseCategoryRepository categories;
    private final TenantAccess access;
    private final AuditService audit;

    public ExpenseSetupService(VendorRepository vendors, ExpenseCategoryRepository categories, TenantAccess access, AuditService audit) {
        this.vendors = vendors;
        this.categories = categories;
        this.access = access;
        this.audit = audit;
    }

    /** Called during society onboarding, inside its transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void createDefaultCategories(UUID apartmentId, UUID actorId) {
        for (String[] d : DEFAULT_CATEGORIES) {
            if (!categories.existsByApartmentIdAndCode(apartmentId, d[0])) {
                categories.save(new ExpenseCategory(apartmentId, d[0], d[1], d[2], Boolean.parseBoolean(d[3]), actorId));
            }
        }
    }

    // ------------------------------------------------------------------ vendors

    @Transactional(readOnly = true)
    public List<VendorView> vendors(UUID apartmentId) {
        access.require(apartmentId, Permission.EXPENSE_READ);
        return vendors.findByApartmentIdOrderByName(apartmentId).stream().map(ExpenseSetupService::view).toList();
    }

    @Transactional
    public VendorView createVendor(UUID apartmentId, VendorRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.EXPENSE_WRITE);
        String name = req.name().trim();
        if (vendors.nameTaken(apartmentId, name)) {
            throw ApiException.conflict("VENDOR_EXISTS", "A vendor with this name already exists");
        }
        Vendor v = vendors.save(new Vendor(apartmentId, name, trimToNull(req.contact()), actor.userId()));
        audit.record(apartmentId, "VENDOR_CREATED", "VENDOR", v.getId(), Map.of("name", name));
        return view(v);
    }

    @Transactional
    public VendorView updateVendor(UUID apartmentId, UUID id, VendorRequest req) {
        access.require(apartmentId, Permission.EXPENSE_WRITE);
        Vendor v = vendors.findByApartmentIdAndId(apartmentId, id).orElseThrow(() -> ApiException.notFound("VENDOR_NOT_FOUND"));
        if (req.version() == null || !Objects.equals(req.version(), v.getVersion())) {
            throw ApiException.conflict("STALE_VERSION", "The record was changed by someone else; reload and retry");
        }
        String name = req.name().trim();
        if (!name.equalsIgnoreCase(v.getName()) && vendors.nameTaken(apartmentId, name)) {
            throw ApiException.conflict("VENDOR_EXISTS", "A vendor with this name already exists");
        }
        v.update(name, trimToNull(req.contact()), req.active() == null || req.active());
        audit.record(apartmentId, "VENDOR_UPDATED", "VENDOR", v.getId(), Map.of("name", name, "active", v.isActive()));
        return view(vendors.saveAndFlush(v));
    }

    // ------------------------------------------------------------------ categories

    @Transactional(readOnly = true)
    public List<CategoryView> categories(UUID apartmentId) {
        access.require(apartmentId, Permission.STATEMENT_READ);
        return categories.findByApartmentIdOrderByCode(apartmentId).stream().map(ExpenseSetupService::view).toList();
    }

    @Transactional
    public CategoryView createCategory(UUID apartmentId, CategoryRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.EXPENSE_CATEGORY_WRITE);
        if (req.code() == null) {
            throw ApiException.badRequest("CODE_REQUIRED", "A category code is required");
        }
        if (categories.existsByApartmentIdAndCode(apartmentId, req.code())) {
            throw ApiException.conflict("CATEGORY_EXISTS", "A category with this code already exists");
        }
        ExpenseCategory c = categories.save(new ExpenseCategory(apartmentId, req.code(), req.labelEn().trim(), req.labelTe().trim(),
                req.water(), actor.userId()));
        audit.record(apartmentId, "EXPENSE_CATEGORY_CREATED", "EXPENSE_CATEGORY", c.getId(), Map.of("code", c.getCode()));
        return view(c);
    }

    @Transactional
    public CategoryView updateCategory(UUID apartmentId, UUID id, CategoryRequest req) {
        access.require(apartmentId, Permission.EXPENSE_CATEGORY_WRITE);
        ExpenseCategory c = categories.findByApartmentIdAndId(apartmentId, id).orElseThrow(() -> ApiException.notFound("CATEGORY_NOT_FOUND"));
        if (req.version() == null || !Objects.equals(req.version(), c.getVersion())) {
            throw ApiException.conflict("STALE_VERSION", "The record was changed by someone else; reload and retry");
        }
        c.update(req.labelEn().trim(), req.labelTe().trim(), req.active() == null || req.active());
        audit.record(apartmentId, "EXPENSE_CATEGORY_UPDATED", "EXPENSE_CATEGORY", c.getId(), Map.of("code", c.getCode(), "active", c.isActive()));
        return view(categories.saveAndFlush(c));
    }

    static VendorView view(Vendor v) {
        return new VendorView(v.getId(), v.getName(), v.getContact(), v.isActive(), v.getVersion());
    }

    static CategoryView view(ExpenseCategory c) {
        return new CategoryView(c.getId(), c.getCode(), c.getLabelEn(), c.getLabelTe(), c.isWater(), c.isActive(), c.getVersion());
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
