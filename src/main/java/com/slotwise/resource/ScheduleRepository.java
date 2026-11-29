package com.slotwise.resource;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ScheduleRepository extends JpaRepository<ScheduleEntry, UUID> {

    @Query("select s from ScheduleEntry s where s.resourceId = :resourceId order by s.dayOfWeek, s.opensAt")
    List<ScheduleEntry> findAllForResource(@Param("resourceId") UUID resourceId);

    @Query("select s from ScheduleEntry s where s.resourceId = :resourceId and s.dayOfWeek = :day order by s.opensAt")
    List<ScheduleEntry> findForDay(@Param("resourceId") UUID resourceId, @Param("day") short day);

    /** Bulk delete, flushed first; used inside the replace-schedule transaction before the new rows are inserted. */
    @Modifying(flushAutomatically = true)
    @Query("delete from ScheduleEntry s where s.resourceId = :resourceId")
    void deleteAllForResource(@Param("resourceId") UUID resourceId);
}
