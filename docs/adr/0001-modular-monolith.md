# ADR-0001: Modular monolith on Spring Boot 3.5 / Java 21

Status: Accepted (provisional, owner may change) — 2026-11-27

## Context
Solo developer, pilot of 50 flats, design target 1,000 societies. Spec §4 asks for a modular
monolith, no Kafka/Kubernetes, and pinned supported versions.

## Decision
* One Spring Boot application (`backend/`), Java 21 bytecode (`maven.compiler.release=21`).
  Runtime image uses Temurin 21 LTS. Local builds may use any JDK ≥ 21.
* Spring Boot **3.5.16** (latest 3.5.x patch on Maven Central, checked 2026-11-27). Spring Boot
  4.x exists; migrating is a separate decision once 3.5 support status is confirmed by the owner.
* Packages per module under `com.mananivaas`. Modules talk through services, never through each
  other's repositories.
* Spring MVC, Security, Data JPA/Hibernate, Flyway, Bean Validation, springdoc OpenAPI.
* DTOs are Java records with static mapping functions. MapStruct (suggested in the spec) is
  deferred: hand mapping is clearer at the current size; revisit if mapping code grows.
* Background work (M2+) via DB-claimed jobs (`FOR UPDATE SKIP LOCKED`) and a transactional outbox,
  no message broker.

## Consequences
Single deployable, simple local dev. Module boundaries are a code-review discipline; an ArchUnit
rule can be added if they erode.
