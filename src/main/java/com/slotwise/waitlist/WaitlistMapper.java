package com.slotwise.waitlist;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;

import com.slotwise.common.SimulatedFacility;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.waitlist.dto.WaitlistEntryResponse;
import com.slotwise.waitlist.dto.WaitlistQueueItem;

/** Builds response DTOs, loading resource names in bulk. Call inside a transaction. */
@Component
class WaitlistMapper {

    private final ResourceRepository resources;
    private final WaitlistRepository entries;
    private final Clock clock;

    WaitlistMapper(ResourceRepository resources, WaitlistRepository entries, Clock clock) {
        this.resources = resources;
        this.entries = entries;
        this.clock = clock;
    }

    /** For the entries' owner. */
    List<WaitlistEntryResponse> forOwner(List<WaitlistEntry> list) {
        Map<UUID, Resource> byId = load(list);
        Instant now = clock.instant();
        return list.stream().map(entry -> {
            Resource resource = byId.get(entry.getResourceId());
            ZoneId zone = ZoneId.of(resource.getTimeZone());
            boolean waiting = entry.getStatus() == WaitlistStatus.WAITING;
            boolean offered = entry.getStatus() == WaitlistStatus.OFFERED;
            Integer position = waiting ? (int) (1 + entries.countAheadOverlapping(entry.getResourceId(),
                    entry.getStartsAt(), entry.getEndsAt(), entry.getCreatedAt(), entry.getId())) : null;
            boolean simulated = SimulatedFacility.isSimulated(resource.getCategory());
            return new WaitlistEntryResponse(entry.getId(), entry.getOrganizationId(), entry.getResourceId(),
                    resource.getName(), resource.getTimeZone(), entry.getStartsAt(), entry.getEndsAt(),
                    LocalDateTime.ofInstant(entry.getStartsAt(), zone), LocalDateTime.ofInstant(entry.getEndsAt(), zone),
                    entry.getStatus(), position, entry.getOfferedAt(), entry.getOfferExpiresAt(),
                    entry.getReservationId(), entry.getClosedAt(), entry.getCloseReason(), entry.getCloseDetail(),
                    entry.getCreatedAt(), offered && now.isBefore(entry.getOfferExpiresAt()), offered,
                    entry.getStatus().isActive(), simulated,
                    SimulatedFacility.waitlistLabel(entry.getStatus().name(), simulated));
        }).toList();
    }

    WaitlistEntryResponse forOwner(WaitlistEntry entry) {
        return forOwner(List.of(entry)).get(0);
    }

    /** For managers and administrators: no person is identified. {@code offset} is the rank of the first entry. */
    List<WaitlistQueueItem> forManagers(List<WaitlistEntry> list, int offset) {
        Map<UUID, Resource> byId = load(list);
        return IntStream.range(0, list.size()).mapToObj(i -> {
            WaitlistEntry entry = list.get(i);
            Resource resource = byId.get(entry.getResourceId());
            ZoneId zone = ZoneId.of(resource.getTimeZone());
            boolean simulated = SimulatedFacility.isSimulated(resource.getCategory());
            return new WaitlistQueueItem(entry.getId(), offset + i + 1, entry.getStartsAt(), entry.getEndsAt(),
                    LocalDateTime.ofInstant(entry.getStartsAt(), zone), LocalDateTime.ofInstant(entry.getEndsAt(), zone),
                    entry.getStatus(), entry.getOfferExpiresAt(), entry.getCreatedAt(), entry.getCloseReason(), simulated,
                    SimulatedFacility.waitlistLabel(entry.getStatus().name(), simulated));
        }).toList();
    }

    private Map<UUID, Resource> load(List<WaitlistEntry> list) {
        Map<UUID, Resource> byId = new HashMap<>();
        resources.findAllById(list.stream().map(WaitlistEntry::getResourceId).distinct().toList())
                .forEach(resource -> byId.put(resource.getId(), resource));
        return byId;
    }
}
