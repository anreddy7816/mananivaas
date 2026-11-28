package com.mananivaas.membership;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Lock;

import com.mananivaas.common.persistence.TenantRepository;

import jakarta.persistence.LockModeType;

public interface InvitationRepository extends TenantRepository<Invitation> {

    /**
     * Lookup by unguessable token hash, used before the tenant is known (invite acceptance). The
     * tenant is then taken from the invitation row itself, never from the request.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Invitation> findByTokenHash(String tokenHash);

    List<Invitation> findByApartmentIdAndMembershipIdOrderByCreatedAtDesc(UUID apartmentId, UUID membershipId);
}
