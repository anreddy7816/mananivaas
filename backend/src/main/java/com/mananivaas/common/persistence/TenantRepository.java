package com.mananivaas.common.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;

/**
 * Deliberately NOT a CrudRepository: there is no unscoped {@code findById}/{@code findAll}. Every
 * read must name the tenant (ADR-0003). Enforced by {@code RepositoryIsolationIT}.
 */
@NoRepositoryBean
public interface TenantRepository<T extends TenantEntity> extends Repository<T, UUID> {

    <S extends T> S save(S entity);

    <S extends T> Iterable<S> saveAll(Iterable<S> entities);

    /** Flushes so the returned entity carries its incremented {@code @Version}. */
    <S extends T> S saveAndFlush(S entity);

    Optional<T> findByApartmentIdAndId(UUID apartmentId, UUID id);

    long countByApartmentId(UUID apartmentId);
}
