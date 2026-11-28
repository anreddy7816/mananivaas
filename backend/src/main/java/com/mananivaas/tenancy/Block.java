package com.mananivaas.tenancy;

import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "blocks")
public class Block extends TenantEntity {

    @Column(name = "code", nullable = false)
    private String code;

    @Column(name = "name")
    private String name;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Block() {
    }

    public Block(UUID apartmentId, String code, String name, UUID createdBy) {
        super(apartmentId, createdBy);
        this.code = code;
        this.name = name;
    }

    public String getCode() { return code; }
    public String getName() { return name; }
    public Long getVersion() { return version; }
}
