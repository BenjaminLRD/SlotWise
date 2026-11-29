package com.slotwise.waitlist;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.slotwise.organization.OrganizationAccess;

/**
 * Authorization oracle for single waitlist entries, published to SpEL as {@code @waitlistAccess}. An entry is
 * personal: only the user who owns it may see or act on it, and only while they hold an active membership of the
 * active organization. Administrators and managers get the anonymous per-resource queue instead (see
 * {@code WaitlistService#listForResource}). The tenant is derived from the entry row, never from the request, and
 * an unknown id and somebody else's id are both "no" (403).
 */
@Component("waitlistAccess")
public class WaitlistAccess {

    private final WaitlistRepository entries;
    private final OrganizationAccess organizations;

    WaitlistAccess(WaitlistRepository entries, OrganizationAccess organizations) {
        this.entries = entries;
        this.organizations = organizations;
    }

    @Transactional(readOnly = true)
    public boolean isOwner(UUID entryId) {
        if (entryId == null) {
            return false;
        }
        Optional<WaitlistRef> ref = entries.findRef(entryId);
        return ref.isPresent()
                && organizations.currentUserId().filter(ref.get().userId()::equals).isPresent()
                && organizations.activeRole(ref.get().organizationId()).isPresent();
    }
}
