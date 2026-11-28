package com.mananivaas.membership;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

public interface MembershipRepository extends TenantRepository<Membership> {

    Optional<Membership> findByApartmentIdAndUserIdAndRole(UUID apartmentId, UUID userId, Role role);

    List<Membership> findByApartmentIdAndUserId(UUID apartmentId, UUID userId);

    long countByApartmentIdAndRoleAndStatus(UUID apartmentId, Role role, Membership.Status status);

    /** Platform-level: a user's memberships across societies (for /me). Scoped by user, not tenant. */
    List<Membership> findByUserIdAndStatus(UUID userId, Membership.Status status);

    @Query(value = """
            select m from Membership m, com.mananivaas.identity.User u
            where m.apartmentId = :apartmentId and u.id = m.userId
              and (:role is null or m.role = :role)
              and (:status is null or m.status = :status)
              and (:q is null or lower(u.fullName) like :q or u.email like :q or u.mobile like :q)
            """,
            countQuery = """
            select count(m) from Membership m, com.mananivaas.identity.User u
            where m.apartmentId = :apartmentId and u.id = m.userId
              and (:role is null or m.role = :role)
              and (:status is null or m.status = :status)
              and (:q is null or lower(u.fullName) like :q or u.email like :q or u.mobile like :q)
            """)
    Page<Membership> search(@Param("apartmentId") UUID apartmentId, @Param("role") Role role,
                            @Param("status") Membership.Status status, @Param("q") String qLikePattern, Pageable pageable);
}
