package com.mananivaas.tenancy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantRepository;

public interface BlockRepository extends TenantRepository<Block> {
    List<Block> findByApartmentIdOrderByCode(UUID apartmentId);

    Optional<Block> findByApartmentIdAndCode(UUID apartmentId, String code);
}
