package com.mananivaas.membership;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

public interface FlatMemberRepository extends TenantRepository<FlatMember> {

    List<FlatMember> findByApartmentIdAndFlatIdOrderByStartDate(UUID apartmentId, UUID flatId);

    List<FlatMember> findByApartmentIdAndMembershipIdIn(UUID apartmentId, Collection<UUID> membershipIds);

    @Query("""
            select count(fm) > 0 from FlatMember fm
            where fm.apartmentId = :apartmentId and fm.flatId = :flatId
              and fm.billingResponsible = true and fm.endDate is null
            """)
    boolean hasOpenBillingResponsible(@Param("apartmentId") UUID apartmentId, @Param("flatId") UUID flatId);
}
