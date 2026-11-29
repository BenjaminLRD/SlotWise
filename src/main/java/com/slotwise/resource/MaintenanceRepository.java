package com.slotwise.resource;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every query carries the resource id; a maintenance id alone never addresses a row. */
public interface MaintenanceRepository extends JpaRepository<MaintenancePeriod, UUID> {

    Optional<MaintenancePeriod> findByIdAndResourceId(UUID id, UUID resourceId);

    @Query(value = """
            select m from MaintenancePeriod m
            where m.resourceId = :resourceId and (:includeCancelled = true or m.cancelledAt is null)
            order by m.startsAt desc, m.id desc
            """, countQuery = """
            select count(m) from MaintenancePeriod m
            where m.resourceId = :resourceId and (:includeCancelled = true or m.cancelledAt is null)
            """)
    Page<MaintenancePeriod> findPageForResource(@Param("resourceId") UUID resourceId,
            @Param("includeCancelled") boolean includeCancelled, Pageable pageable);

    /** Active periods that have not ended yet, soonest first; pass a small page for "what is coming up". */
    @Query("""
            select m from MaintenancePeriod m
            where m.resourceId = :resourceId and m.cancelledAt is null and m.endsAt > :now
            order by m.startsAt, m.id
            """)
    List<MaintenancePeriod> findUpcoming(@Param("resourceId") UUID resourceId, @Param("now") Instant now, Pageable pageable);

    /** Active periods that intersect the half-open window {@code [from, to)}. */
    @Query("""
            select m from MaintenancePeriod m
            where m.resourceId = :resourceId and m.cancelledAt is null
              and m.startsAt < :to and m.endsAt > :from
            order by m.startsAt, m.id
            """)
    List<MaintenancePeriod> findActiveIntersecting(@Param("resourceId") UUID resourceId,
            @Param("from") Instant from, @Param("to") Instant to);

    /** Active periods overlapping {@code [start, end)}, ignoring the one being edited (pass a random id when creating). */
    @Query("""
            select count(m) from MaintenancePeriod m
            where m.resourceId = :resourceId and m.cancelledAt is null and m.id <> :excludedId
              and m.startsAt < :end and m.endsAt > :start
            """)
    long countOverlapping(@Param("resourceId") UUID resourceId, @Param("start") Instant start,
            @Param("end") Instant end, @Param("excludedId") UUID excludedId);
}
