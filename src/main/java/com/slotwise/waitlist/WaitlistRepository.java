package com.slotwise.waitlist;

import java.time.Instant;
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
 * Callers authorize through {@link WaitlistAccess} or the resource's access oracle first. The locking queries
 * must only be used after the resource row has been locked (the global lock order is resource, then entries,
 * then reservations).
 */
interface WaitlistRepository extends JpaRepository<WaitlistEntry, UUID>, JpaSpecificationExecutor<WaitlistEntry> {

    @Query("select new com.slotwise.waitlist.WaitlistRef(e.organizationId, e.resourceId, e.userId) "
            + "from WaitlistEntry e where e.id = :id")
    Optional<WaitlistRef> findRef(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from WaitlistEntry e where e.id = :id")
    Optional<WaitlistEntry> findByIdForUpdate(@Param("id") UUID id);

    /** The resource's waiting entries in FIFO order (earliest created_at, then id), locked. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select e from WaitlistEntry e
            where e.resourceId = :resourceId and e.status = com.slotwise.waitlist.WaitlistStatus.WAITING
            order by e.createdAt, e.id
            """)
    List<WaitlistEntry> findQueueForUpdate(@Param("resourceId") UUID resourceId);

    /** Offers of the resource whose time has run out, locked. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select e from WaitlistEntry e
            where e.resourceId = :resourceId and e.status = com.slotwise.waitlist.WaitlistStatus.OFFERED
              and e.offerExpiresAt <= :now
            order by e.offerExpiresAt, e.id
            """)
    List<WaitlistEntry> findDueOffersForUpdate(@Param("resourceId") UUID resourceId, @Param("now") Instant now);

    @Query("""
            select e from WaitlistEntry e
            where e.userId = :userId and e.resourceId = :resourceId and e.startsAt = :start and e.endsAt = :end
              and e.status in (com.slotwise.waitlist.WaitlistStatus.WAITING, com.slotwise.waitlist.WaitlistStatus.OFFERED)
            """)
    Optional<WaitlistEntry> findActive(@Param("userId") UUID userId, @Param("resourceId") UUID resourceId,
            @Param("start") Instant start, @Param("end") Instant end);

    @Query("""
            select count(e) from WaitlistEntry e
            where e.userId = :userId and e.resourceId = :resourceId
              and e.status in (com.slotwise.waitlist.WaitlistStatus.WAITING, com.slotwise.waitlist.WaitlistStatus.OFFERED)
            """)
    long countActive(@Param("userId") UUID userId, @Param("resourceId") UUID resourceId);

    @Query("select max(e.createdAt) from WaitlistEntry e where e.resourceId = :resourceId")
    Optional<Instant> latestCreatedAt(@Param("resourceId") UUID resourceId);

    /** WAITING entries of the resource overlapping the interval that are ahead in the queue. */
    @Query("""
            select count(e) from WaitlistEntry e
            where e.resourceId = :resourceId and e.status = com.slotwise.waitlist.WaitlistStatus.WAITING
              and e.startsAt < :end and e.endsAt > :start
              and (e.createdAt < :createdAt or (e.createdAt = :createdAt and e.id < :id))
            """)
    long countAheadOverlapping(@Param("resourceId") UUID resourceId, @Param("start") Instant start,
            @Param("end") Instant end, @Param("createdAt") Instant createdAt, @Param("id") UUID id);

    /** Resources that have something for the worker to do: a waiting entry or an offer that ran out. */
    @Query("""
            select distinct e.resourceId from WaitlistEntry e
            where e.status = com.slotwise.waitlist.WaitlistStatus.WAITING
               or (e.status = com.slotwise.waitlist.WaitlistStatus.OFFERED and e.offerExpiresAt <= :now)
            order by e.resourceId
            """)
    List<UUID> findResourcesNeedingSettle(@Param("now") Instant now);
}
