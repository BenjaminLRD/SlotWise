package com.slotwise.organization;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every query is scoped by organization and/or the owning user; there is no unscoped lookup by member id. */
public interface OrganizationMemberRepository extends JpaRepository<OrganizationMember, UUID> {

    /** The role the user currently holds in an ACTIVE organization through an ACTIVE membership, if any. */
    @Query("""
            select m.role from OrganizationMember m
            where m.organization.id = :organizationId and m.user.id = :userId
              and m.status = com.slotwise.organization.MembershipStatus.ACTIVE
              and m.organization.status = com.slotwise.organization.OrganizationStatus.ACTIVE
            """)
    Optional<Role> findActiveRole(@Param("organizationId") UUID organizationId, @Param("userId") UUID userId);

    @Query("""
            select m from OrganizationMember m join fetch m.user
            where m.organization.id = :organizationId and m.user.id = :userId
            """)
    Optional<OrganizationMember> findInOrganization(@Param("organizationId") UUID organizationId,
            @Param("userId") UUID userId);

    /**
     * One page of the organization's members, in a deterministic order (join date, then id as the unique tie-breaker). The
     * organization filter and the paging are both in the query itself: nothing is loaded and sliced in memory.
     */
    @Query(value = """
            select m from OrganizationMember m join fetch m.user
            where m.organization.id = :organizationId
            order by m.createdAt, m.id
            """, countQuery = "select count(m) from OrganizationMember m where m.organization.id = :organizationId")
    Page<OrganizationMember> findPageByOrganization(@Param("organizationId") UUID organizationId, Pageable pageable);

    @Query("""
            select m from OrganizationMember m join fetch m.organization
            where m.user.id = :userId
            order by m.organization.name, m.id
            """)
    List<OrganizationMember> findAllByUser(@Param("userId") UUID userId);

    @Query("""
            select count(m) from OrganizationMember m
            where m.organization.id = :organizationId and m.user.id <> :excludedUserId
              and m.role = com.slotwise.organization.Role.ADMIN
              and m.status = com.slotwise.organization.MembershipStatus.ACTIVE
            """)
    long countOtherActiveAdmins(@Param("organizationId") UUID organizationId,
            @Param("excludedUserId") UUID excludedUserId);

    boolean existsByOrganizationIdAndUserId(UUID organizationId, UUID userId);
}
