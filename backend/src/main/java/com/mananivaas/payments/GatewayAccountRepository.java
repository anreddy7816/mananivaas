package com.mananivaas.payments;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

public interface GatewayAccountRepository extends TenantRepository<GatewayAccount> {

    List<GatewayAccount> findByApartmentIdOrderByCreatedAt(UUID apartmentId);

    Optional<GatewayAccount> findByApartmentIdAndProviderAndStatus(UUID apartmentId, String provider, GatewayAccount.Status status);

    /**
     * The trusted merchant -> tenant mapping used by webhooks; the only lookup not starting from a
     * tenant id, because resolving the tenant is its purpose.
     */
    @Query("select g from GatewayAccount g where g.provider = :provider and g.merchantRef = :merchantRef")
    Optional<GatewayAccount> resolveMerchant(@Param("provider") String provider, @Param("merchantRef") String merchantRef);
}
