package com.mananivaas.tenancy;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** The tenant table itself; tenant routes must still pass {@code TenantAccess} before using it. */
public interface ApartmentRepository extends JpaRepository<Apartment, UUID> {
    boolean existsByCode(String code);
}
