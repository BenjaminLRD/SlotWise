package com.slotwise.reservation;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.slotwise.organization.OrganizationAccess;
import com.slotwise.organization.Role;
import com.slotwise.resource.ResourceAccess;

/**
 * Authorization oracle for single reservations, published to SpEL as {@code @reservationAccess}. The tenant is
 * derived from the reservation row, never from the request; an unknown id and a foreign one are both "no".
 *
 * <ul>
 *   <li>{@link #canView}: the booker, an administrator of the organization, or a manager of the resource
 *       (administrator, or RESOURCE_MANAGER assigned to it)</li>
 *   <li>{@link #canCancel}: the booker or an administrator of the organization. Managers do not gain the right to
 *       cancel other people's bookings.</li>
 * </ul>
 * Everyone must hold an <em>active</em> membership of an <em>active</em> organization, so a deactivated member
 * loses access even to their own history.
 */
@Component("reservationAccess")
public class ReservationAccess {

    private final ReservationRepository reservations;
    private final OrganizationAccess organizations;
    private final ResourceAccess resourceAccess;

    ReservationAccess(ReservationRepository reservations, OrganizationAccess organizations,
            ResourceAccess resourceAccess) {
        this.reservations = reservations;
        this.organizations = organizations;
        this.resourceAccess = resourceAccess;
    }

    public boolean canView(UUID reservationId) {
        return decide(reservationId, true);
    }

    public boolean canCancel(UUID reservationId) {
        return decide(reservationId, false);
    }

    private boolean decide(UUID reservationId, boolean managersMayView) {
        if (reservationId == null) {
            return false;
        }
        Optional<ReservationRef> ref = reservations.findRef(reservationId);
        if (ref.isEmpty()) {
            return false;
        }
        Optional<Role> role = organizations.activeRole(ref.get().organizationId());
        if (role.isEmpty()) {
            return false;
        }
        boolean owner = organizations.currentUserId().filter(ref.get().userId()::equals).isPresent();
        if (owner || role.get() == Role.ADMIN) {
            return true;
        }
        return managersMayView && resourceAccess.canManage(ref.get().resourceId());
    }
}
