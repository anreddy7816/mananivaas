package com.mananivaas.expenses;

import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** A supplier or payee (business, e.g. tanker supplier). Names are kept exactly as entered. */
@Entity
@Table(name = "vendors")
public class Vendor extends TenantEntity {

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "contact")
    private String contact;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Vendor() {
    }

    public Vendor(UUID apartmentId, String name, String contact, UUID createdBy) {
        super(apartmentId, createdBy);
        this.name = name;
        this.contact = contact;
    }

    public void update(String name, String contact, boolean active) {
        this.name = name;
        this.contact = contact;
        this.active = active;
    }

    public String getName() { return name; }
    public String getContact() { return contact; }
    public boolean isActive() { return active; }
    public Long getVersion() { return version; }
}
