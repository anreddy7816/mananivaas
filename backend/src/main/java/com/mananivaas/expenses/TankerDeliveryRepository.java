package com.mananivaas.expenses;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantRepository;

public interface TankerDeliveryRepository extends TenantRepository<TankerDelivery> {

    Optional<TankerDelivery> findByApartmentIdAndExpenseId(UUID apartmentId, UUID expenseId);

    List<TankerDelivery> findByApartmentIdAndExpenseIdIn(UUID apartmentId, Collection<UUID> expenseIds);
}
