package com.mananivaas.tenancy;

import java.util.List;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantRepository;

public interface FlatOpeningBalanceRepository extends TenantRepository<FlatOpeningBalance> {
    List<FlatOpeningBalance> findByApartmentIdAndFlatId(UUID apartmentId, UUID flatId);
}
