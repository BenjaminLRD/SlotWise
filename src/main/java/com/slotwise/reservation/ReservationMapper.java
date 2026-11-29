package com.slotwise.reservation;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.slotwise.common.SimulatedFacility;
import com.slotwise.identity.User;
import com.slotwise.identity.UserRepository;
import com.slotwise.organization.OrganizationAccess;
import com.slotwise.reservation.dto.ReservationResponse;
import com.slotwise.resource.Resource;
import com.slotwise.resource.ResourceRepository;

/** Builds response DTOs for a viewer, loading resource and user names in bulk. Call inside a transaction. */
@Component
class ReservationMapper {

    private final ResourceRepository resources;
    private final UserRepository users;
    private final OrganizationAccess organizationAccess;
    private final Clock clock;

    ReservationMapper(ResourceRepository resources, UserRepository users, OrganizationAccess organizationAccess,
            Clock clock) {
        this.resources = resources;
        this.users = users;
        this.organizationAccess = organizationAccess;
        this.clock = clock;
    }

    List<ReservationResponse> map(List<Reservation> reservations) {
        Map<UUID, Resource> resourceById = new HashMap<>();
        resources.findAllById(reservations.stream().map(Reservation::getResourceId).distinct().toList())
                .forEach(resource -> resourceById.put(resource.getId(), resource));
        Map<UUID, String> userNames = new HashMap<>();
        users.findAllById(reservations.stream().map(Reservation::getUserId).distinct().toList())
                .forEach((User user) -> userNames.put(user.getId(), user.getFullName()));
        UUID viewer = organizationAccess.currentUserId().orElse(null);
        Map<UUID, Boolean> adminOf = new HashMap<>();
        Instant now = clock.instant();

        return reservations.stream().map(reservation -> {
            Resource resource = resourceById.get(reservation.getResourceId());
            ZoneId zone = ZoneId.of(resource.getTimeZone());
            boolean admin = adminOf.computeIfAbsent(reservation.getOrganizationId(), organizationAccess::isAdmin);
            boolean mine = reservation.getUserId().equals(viewer);
            boolean canCancel = reservation.isConfirmed() && reservation.getEndsAt().isAfter(now) && (mine || admin);
            boolean simulated = SimulatedFacility.isSimulated(resource.getCategory());
            return new ReservationResponse(reservation.getId(), reservation.getOrganizationId(),
                    reservation.getResourceId(), resource.getName(), resource.getTimeZone(), reservation.getUserId(),
                    userNames.get(reservation.getUserId()), reservation.getStartsAt(), reservation.getEndsAt(),
                    LocalDateTime.ofInstant(reservation.getStartsAt(), zone),
                    LocalDateTime.ofInstant(reservation.getEndsAt(), zone), reservation.getStatus(),
                    reservation.getCancelledAt(), reservation.getCancellationReason(), reservation.getCreatedAt(),
                    canCancel, reservation.getOfferExpiresAt(), simulated,
                    SimulatedFacility.reservationLabel(reservation.getStatus().name(), simulated));
        }).toList();
    }

    ReservationResponse map(Reservation reservation) {
        return map(List.of(reservation)).get(0);
    }
}
