from dg import *

LH = 19


def cls(d, x, y, w, name, fields, methods=(), stereo=None, fill=BLUE_F, stroke=BLUE_S):
    head = 34 if not stereo else 48
    h = head + len(fields) * LH + 10 + (len(methods) * LH + 8 if methods else 0)
    d.rect(x, y, w, h, fill, stroke, 2, 4)
    if stereo:
        d.text(x + w / 2, y + 5, "«" + stereo + "»", 12, anchor="middle", color="#44546A")
        d.text(x + w / 2, y + 20, name, 17, True, anchor="middle")
    else:
        d.text(x + w / 2, y + 8, name, 17, True, anchor="middle")
    d.line([(x, y + head), (x + w, y + head)], stroke, 1.5)
    for i, f in enumerate(fields):
        d.text(x + 10, y + head + 6 + i * LH, f, 13, kind="mono")
    if methods:
        yy = y + head + len(fields) * LH + 10
        d.line([(x, yy), (x + w, yy)], stroke, 1.5)
        for i, m in enumerate(methods):
            d.text(x + 10, yy + 6 + i * LH, m, 13, kind="mono")
    return (x, y, w, h)


def mult(d, x, y, s, anchor="middle"):
    d.text(x, y, s, 13, anchor=anchor, color="#44546A")


def domain(out):
    W, H = 1700, 1200
    d = D(W, H)
    # row 1
    org = cls(d, 30, 30, 360, "Organization", ["UUID id", "String name", "String slug", "String description", "OrganizationStatus status", "String timeZone", "Instant createdAt, updatedAt"], ["rename(String)"])
    mem = cls(d, 480, 30, 340, "OrganizationMember", ["UUID id", "Organization organization", "User user", "Role role", "MembershipStatus status", "Instant createdAt, updatedAt"], ["changeRole(Role)", "changeStatus(MembershipStatus)"])
    usr = cls(d, 910, 30, 340, "User", ["UUID id", "String email", "String passwordHash", "String fullName", "UserStatus status", "Instant createdAt, updatedAt"], ["changeStatus(UserStatus)"])
    ntf = cls(d, 1340, 30, 330, "Notification", ["UUID id", "UUID userId", "NotificationType type", "String title", "String message", "String link", "Instant createdAt, readAt"])
    d.line([(390, 140), (480, 140)], BLUE_S, 1.8)
    mult(d, 410, 118, "1"); mult(d, 462, 118, "0..*")
    d.line([(820, 140), (910, 140)], BLUE_S, 1.8)
    mult(d, 840, 118, "0..*"); mult(d, 893, 118, "1")
    d.line([(1250, 130), (1340, 130)], BLUE_S, 1.8, dash="6 4")
    mult(d, 1270, 108, "1"); mult(d, 1322, 108, "0..*")
    d.text(1295, 138, "userId", 12, anchor="middle", color="#44546A")

    # resource and its parts
    res = cls(d, 470, 400, 340, "Resource", ["UUID id", "UUID organizationId", "String name, description", "String category, location", "int capacity", "String timeZone", "ResourceStatus status", "Instant createdAt, updatedAt"], ["rename(String)", "changeStatus(ResourceStatus)"])
    sch = cls(d, 30, 400, 340, "ScheduleEntry", ["UUID id", "UUID resourceId", "short dayOfWeek  (1..7)", "LocalTime opensAt", "LocalTime closesAt"])
    mnt = cls(d, 30, 600, 340, "MaintenancePeriod", ["UUID id", "UUID resourceId", "Instant startsAt, endsAt", "String reason", "UUID createdBy", "Instant cancelledAt"], ["cancel(Instant)"])
    mgr = cls(d, 30, 840, 340, "ManagerAssignment", ["UUID id", "UUID organizationId", "UUID resourceId", "UUID userId", "UUID assignedBy", "Instant createdAt"])
    pol = cls(d, 910, 400, 340, "ReservationPolicy", ["UUID resourceId  (PK)", "int minDurationMinutes", "int maxDurationMinutes", "int slotMinutes", "int maxAdvanceDays", "int minNoticeMinutes", "int cancellationCutoffMinutes", "int maxActivePerUser"])
    rsv = cls(d, 910, 700, 340, "Reservation", ["UUID id, organizationId", "UUID resourceId, userId", "Instant startsAt, endsAt", "ReservationStatus status", "Instant offerExpiresAt", "String idempotencyKey", "String requestFingerprint", "Instant cancelledAt ..."], ["hold(...)  «static»", "cancel(...)", "isConfirmed(), isOffered()"])
    wle = cls(d, 1340, 600, 330, "WaitlistEntry", ["UUID id, organizationId", "UUID resourceId, userId", "Instant startsAt, endsAt", "WaitlistStatus status", "Instant offeredAt", "Instant offerExpiresAt", "UUID reservationId", "Instant closedAt", "CloseReason closeReason"], ["offer(UUID, Instant, Instant)", "book(Instant)", "close(...)"])
    L = dict(color=BLUE_S, sw=1.8, dash="6 4")
    d.line([(130, 234), (130, 330), (640, 330), (640, 400)], **L)
    mult(d, 150, 242, "1", "start"); mult(d, 656, 374, "0..*", "start")
    d.text(380, 308, "organizationId", 12, anchor="middle", color="#44546A")
    d.line([(470, 440), (370, 440)], **L); mult(d, 452, 418, "1"); mult(d, 388, 418, "0..*")
    d.line([(470, 540), (430, 540), (430, 640), (370, 640)], **L); mult(d, 452, 518, "1"); mult(d, 388, 618, "0..*")
    d.line([(470, 610), (450, 610), (450, 880), (370, 880)], **L); mult(d, 462, 588, "1", "middle"); mult(d, 388, 858, "0..*")
    d.line([(810, 440), (910, 440)], **L); mult(d, 828, 418, "1"); mult(d, 893, 418, "0..1")
    d.line([(590, 642), (590, 790), (910, 790)], **L); mult(d, 606, 650, "1", "start"); mult(d, 893, 768, "0..*")
    d.line([(810, 610), (860, 610), (860, 650), (1340, 650)], **L); mult(d, 828, 588, "1"); mult(d, 1322, 628, "0..*")
    d.line([(1250, 800), (1340, 800)], **L); mult(d, 1268, 778, "0..1"); mult(d, 1322, 778, "0..1")
    d.text(1295, 806, "hold", 12, anchor="middle", color="#44546A")
    # enumerations and note
    cls(d, 470, 1030, 240, "Role / ReservationStatus", ["USER, RESOURCE_MANAGER, ADMIN", "CONFIRMED, OFFERED, CANCELLED"], stereo="enumerations", fill=GRAY_F, stroke=GRAY_S)
    cls(d, 730, 1030, 240, "ResourceStatus", ["ACTIVE", "INACTIVE", "UNDER_MAINTENANCE"], stereo="enumeration", fill=GRAY_F, stroke=GRAY_S)
    cls(d, 1340, 930, 230, "WaitlistStatus", ["WAITING", "OFFERED", "BOOKED", "EXPIRED", "CANCELLED", "INELIGIBLE"], stereo="enumeration", fill=GRAY_F, stroke=GRAY_S)
    d.rect(990, 1010, 330, 140, "#FFFDF3", AMBER_S, 1.5, 6)
    d.lines(1004, 1020, ["Solid line: JPA association", "(@ManyToOne).", "Dashed line: reference by id column;", "the entity stores a UUID, not an object.", "Links to User by userId are not repeated."], 13, lh=21)
    d.save(out)


if __name__ == "__main__":
    import sys
    domain(sys.argv[1])
