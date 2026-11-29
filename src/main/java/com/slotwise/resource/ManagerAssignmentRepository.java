package com.slotwise.resource;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.slotwise.organization.OrganizationMember;

public interface ManagerAssignmentRepository extends JpaRepository<ManagerAssignment, UUID> {

    boolean existsByResourceIdAndUserId(UUID resourceId, UUID userId);

    /**
     * Whether the user holds an <em>effective</em> assignment: the membership is ACTIVE, still has the
     * RESOURCE_MANAGER role, and the organization is ACTIVE. Deactivated or demoted members keep the row but
     * lose every privilege it would grant.
     */
    @Query("""
            select count(a) > 0 from ManagerAssignment a, OrganizationMember m
            where a.resourceId = :resourceId and a.userId = :userId
              and m.organization.id = a.organizationId and m.user.id = a.userId
              and m.role = com.slotwise.organization.Role.RESOURCE_MANAGER
              and m.status = com.slotwise.organization.MembershipStatus.ACTIVE
              and m.organization.status = com.slotwise.organization.OrganizationStatus.ACTIVE
            """)
    boolean hasEffectiveAssignment(@Param("resourceId") UUID resourceId, @Param("userId") UUID userId);

    /** Ids of the resources the user effectively manages through assignments (across all organizations). */
    @Query("""
            select a.resourceId from ManagerAssignment a, OrganizationMember m
            where a.userId = :userId
              and m.organization.id = a.organizationId and m.user.id = a.userId
              and m.role = com.slotwise.organization.Role.RESOURCE_MANAGER
              and m.status = com.slotwise.organization.MembershipStatus.ACTIVE
              and m.organization.status = com.slotwise.organization.OrganizationStatus.ACTIVE
            """)
    List<UUID> findEffectiveResourceIds(@Param("userId") UUID userId);

    @Query("""
            select new com.slotwise.resource.ManagerRow(u.id, u.fullName, u.email, m.role, m.status, a.createdAt)
            from ManagerAssignment a, OrganizationMember m, User u
            where a.resourceId = :resourceId
              and u.id = a.userId
              and m.organization.id = a.organizationId and m.user.id = a.userId
            order by u.fullName, u.id
            """)
    List<ManagerRow> findManagers(@Param("resourceId") UUID resourceId);

    /** Resources assigned to one member, always inside one organization. */
    @Query("""
            select r from ManagerAssignment a, Resource r
            where a.organizationId = :organizationId and a.userId = :userId
              and r.id = a.resourceId and r.organizationId = :organizationId
            order by r.name
            """)
    List<Resource> findAssignedResources(@Param("organizationId") UUID organizationId,
            @Param("userId") UUID userId);

    /** Active RESOURCE_MANAGER members of the organization not yet assigned to the resource. */
    @Query(value = """
            select m from OrganizationMember m join fetch m.user u
            where m.organization.id = :organizationId
              and m.role = com.slotwise.organization.Role.RESOURCE_MANAGER
              and m.status = com.slotwise.organization.MembershipStatus.ACTIVE
              and not exists (select 1 from ManagerAssignment a
                              where a.resourceId = :resourceId and a.userId = u.id)
            order by u.fullName, u.id
            """, countQuery = """
            select count(m) from OrganizationMember m
            where m.organization.id = :organizationId
              and m.role = com.slotwise.organization.Role.RESOURCE_MANAGER
              and m.status = com.slotwise.organization.MembershipStatus.ACTIVE
              and not exists (select 1 from ManagerAssignment a
                              where a.resourceId = :resourceId and a.userId = m.user.id)
            """)
    Page<OrganizationMember> findEligible(@Param("organizationId") UUID organizationId,
            @Param("resourceId") UUID resourceId, Pageable pageable);

    @Modifying(flushAutomatically = true)
    @Query("delete from ManagerAssignment a where a.resourceId = :resourceId and a.userId = :userId")
    int deleteAssignment(@Param("resourceId") UUID resourceId, @Param("userId") UUID userId);
}
