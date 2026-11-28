package com.mananivaas.billing;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;


public interface BillingRuleRepository extends TenantRepository<BillingRule> {
    List<BillingRule> findByApartmentIdOrderByEffectiveFromDesc(UUID apartmentId);

    @Query("select coalesce(max(r.ruleVersion), 0) from BillingRule r where r.apartmentId = :apartmentId")
    int maxVersion(@Param("apartmentId") UUID apartmentId);
}
