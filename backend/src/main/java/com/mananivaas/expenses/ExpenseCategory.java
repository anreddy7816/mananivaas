package com.mananivaas.expenses;

import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Bilingual expense category. {@code water} categories require tanker details (litres, supplier, date). */
@Entity
@Table(name = "expense_categories")
public class ExpenseCategory extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false)
    private String code;

    @Column(name = "label_en", nullable = false)
    private String labelEn;

    @Column(name = "label_te", nullable = false)
    private String labelTe;

    @Column(name = "water", nullable = false, updatable = false)
    private boolean water;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected ExpenseCategory() {
    }

    public ExpenseCategory(UUID apartmentId, String code, String labelEn, String labelTe, boolean water, UUID createdBy) {
        super(apartmentId, createdBy);
        this.code = code;
        this.labelEn = labelEn;
        this.labelTe = labelTe;
        this.water = water;
    }

    public void update(String labelEn, String labelTe, boolean active) {
        this.labelEn = labelEn;
        this.labelTe = labelTe;
        this.active = active;
    }

    public String getCode() { return code; }
    public String getLabelEn() { return labelEn; }
    public String getLabelTe() { return labelTe; }
    public boolean isWater() { return water; }
    public boolean isActive() { return active; }
    public Long getVersion() { return version; }
}
