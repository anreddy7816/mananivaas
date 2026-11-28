package com.mananivaas.cashbook;

import java.util.List;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantRepository;

public interface FinancialAccountRepository extends TenantRepository<FinancialAccount> {
    List<FinancialAccount> findByApartmentIdOrderByName(UUID apartmentId);

    boolean existsByApartmentIdAndName(UUID apartmentId, String name);
}
