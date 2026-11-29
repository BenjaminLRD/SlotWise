package com.slotwise.reservation;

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

/** Callers authorize through {@link ReservationAccess} or the resource's organization before using these. */
public interface ReservationRepository extends JpaRepository<Reservation, UUID>, JpaSpecificationExecutor<Reservation> {

    @Query("select new com.slotwise.reservation.ReservationRef(r.organizationId, r.resourceId, r.userId) "
            + "from Reservation r where r.id = :id")
    Optional<ReservationRef> findRef(@Param("id") UUID id);

    /** Serializes cancellations of the same reservation. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> findByIdForUpdate(@Param("id") UUID id);

    Optional<Reservation> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey);

    /**
     * Reservations of the resource that occupy time (CONFIRMED or OFFERED) overlapping {@code [start, end)}.
     *
     * <p>Written with the range operator {@code &&} and the same status predicate as the exclusion constraint
     * {@code ex_reservations_no_overlap}, so PostgreSQL answers it from that GiST index. The equivalent
     * {@code starts_at < :end AND ends_at > :start} cannot use the index and reads every earlier reservation of the
     * resource: measured with 30,000 historical reservations on one resource, 40 to 300 ms against under 1 ms. This
     * query runs inside the booking transaction while the resource row is locked, so it must stay cheap as history
     * grows. Overlap semantics are identical ({@code [s,e) && [f,t)} iff {@code s < t AND f < e}).
     */
    @Query(value = """
            select count(*) from reservations r
            where r.resource_id = :resourceId and r.status in ('CONFIRMED', 'OFFERED')
              and tstzrange(r.starts_at, r.ends_at, '[)') && tstzrange(cast(:start as timestamptz), cast(:end as timestamptz), '[)')
            """, nativeQuery = true)
    long countOverlapping(@Param("resourceId") UUID resourceId, @Param("start") Instant start,
            @Param("end") Instant end);

    /** The user's confirmed reservations and pending offers of the resource that have not ended yet. */
    @Query("""
            select count(r) from Reservation r
            where r.resourceId = :resourceId and r.userId = :userId
              and r.status <> com.slotwise.reservation.ReservationStatus.CANCELLED and r.endsAt > :now
            """)
    long countActiveForUser(@Param("resourceId") UUID resourceId, @Param("userId") UUID userId,
            @Param("now") Instant now);

    /** Time-occupying reservations (CONFIRMED and OFFERED) intersecting the window; uses the exclusion constraint's GiST index (see above). */
    @Query(value = """
            select r.* from reservations r
            where r.resource_id = :resourceId and r.status in ('CONFIRMED', 'OFFERED')
              and tstzrange(r.starts_at, r.ends_at, '[)') && tstzrange(cast(:from as timestamptz), cast(:to as timestamptz), '[)')
            order by r.starts_at
            """, nativeQuery = true)
    List<Reservation> findBlockingIntersecting(@Param("resourceId") UUID resourceId, @Param("from") Instant from,
            @Param("to") Instant to);
}
