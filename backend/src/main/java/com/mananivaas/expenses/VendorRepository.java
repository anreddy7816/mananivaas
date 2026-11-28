package com.mananivaas.expenses;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

public interface VendorRepository extends TenantRepository<Vendor> {

    List<Vendor> findByApartmentIdOrderByName(UUID apartmentId);

    List<Vendor> findByApartmentIdAndIdIn(UUID apartmentId, Collection<UUID> ids);

    @Query("select count(v) > 0 from Vendor v where v.apartmentId = :apartmentId and lower(v.name) = lower(:name)")
    boolean nameTaken(@Param("apartmentId") UUID apartmentId, @Param("name") String name);
}
