package com.slotwise.resource;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

/**
 * Callers must have been authorized for the resource's organization first (see {@link ResourceAccess}).
 * List queries are built by {@link ResourceSpecifications}, which always restrict to organizations the caller
 * belongs to.
 */
public interface ResourceRepository extends JpaRepository<Resource, UUID>, JpaSpecificationExecutor<Resource> {

    @Query("select new com.slotwise.resource.ResourceRef(r.organizationId, r.status) from Resource r where r.id = :id")
    Optional<ResourceRef> findRef(@Param("id") UUID id);

    /** Serializes concurrent writers of a resource's schedule and maintenance. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Resource r where r.id = :id")
    Optional<Resource> findByIdForUpdate(@Param("id") UUID id);

    /** One query for a campus overview: everything an ordinary member may see (the soft-deleted are excluded). */
    List<Resource> findByOrganizationIdAndStatusNotOrderByLocationAscNameAsc(UUID organizationId, ResourceStatus status);

    Optional<Resource> findByOrganizationIdAndNameIgnoreCase(UUID organizationId, String name);

    boolean existsByOrganizationIdAndNameIgnoreCase(UUID organizationId, String name);

    boolean existsByOrganizationIdAndNameIgnoreCaseAndIdNot(UUID organizationId, String name, UUID id);

    /** Categories already in use in one organization, to suggest when creating resources. */
    @Query("select distinct r.category from Resource r where r.organizationId = :organizationId order by r.category")
    List<String> findCategories(@Param("organizationId") UUID organizationId);
}
