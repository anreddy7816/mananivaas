package com.mananivaas.attachments;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantRepository;

public interface AttachmentRepository extends TenantRepository<Attachment> {

    List<Attachment> findByApartmentIdAndOwnerTypeAndOwnerIdOrderByCreatedAt(UUID apartmentId, Attachment.OwnerType ownerType, UUID ownerId);

    List<Attachment> findByApartmentIdAndOwnerTypeAndOwnerIdIn(UUID apartmentId, Attachment.OwnerType ownerType, Collection<UUID> ownerIds);
}
