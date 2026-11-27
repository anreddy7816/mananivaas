package com.mananivaas.cashbook;

import com.mananivaas.common.persistence.TenantRepository;
import java.util.List;
import java.util.UUID;

public interface FinancialAccountRepository extends TenantRepository<FinancialAccount> {
    List<FinancialAccount> findByApartmentIdOrderByName(UUID apartmentId);

    boolean existsByApartmentIdAndName(UUID apartmentId, String name);
}
