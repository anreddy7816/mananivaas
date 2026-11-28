package com.mananivaas.tenancy;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

public interface FlatRepository extends TenantRepository<Flat> {

    @Query("""
            select f from Flat f
            where f.apartmentId = :apartmentId
              and (:blockId is null or f.blockId = :blockId)
              and (:active is null or f.active = :active)
              and (:q is null or lower(f.flatCode) like :q)
            """)
    Page<Flat> search(@Param("apartmentId") UUID apartmentId, @Param("blockId") UUID blockId,
                      @Param("active") Boolean active, @Param("q") String qLikePattern, Pageable pageable);

    /** Flats currently assigned to any of the given memberships (resident view). */
    @Query("""
            select distinct f from Flat f, FlatMember fm
            where f.apartmentId = :apartmentId and fm.apartmentId = :apartmentId
              and fm.flatId = f.id and fm.membershipId in :membershipIds
              and fm.startDate <= :today and (fm.endDate is null or fm.endDate >= :today)
            order by f.flatCode
            """)
    List<Flat> findAssigned(@Param("apartmentId") UUID apartmentId,
                            @Param("membershipIds") Collection<UUID> membershipIds, @Param("today") LocalDate today);

    List<Flat> findByApartmentId(UUID apartmentId);
}
