from dg import *


def box(d, x, y, w, name, lines, stereo=None, fill=BLUE_F, stroke=BLUE_S):
    head = 32 if not stereo else 46
    h = head + len(lines) * 18 + 10
    d.rect(x, y, w, h, fill, stroke, 2, 4)
    if stereo:
        d.text(x + w / 2, y + 4, "«" + stereo + "»", 12, anchor="middle", color="#44546A")
        d.text(x + w / 2, y + 19, name, 16, True, anchor="middle")
    else:
        d.text(x + w / 2, y + 7, name, 16, True, anchor="middle")
    d.line([(x, y + head), (x + w, y + head)], stroke, 1.3)
    for i, l in enumerate(lines):
        d.text(x + 9, y + head + 5 + i * 18, l, 13)
    return x, y, w, h


def build(out):
    W, H = 1700, 1130
    d = D(W, H)
    BLU = (BLUE_F, BLUE_S); GRN = (GREEN_F, GREEN_S); GRY = (GRAY_F, GRAY_S); AMB = (AMBER_F, AMBER_S)
    def put(x, yc, w, name, lines, stereo, col):
        # place a box so that its vertical centre is yc
        head = 46
        h = head + len(lines) * 18 + 10
        return box(d, x, yc - h / 2, w, name, lines, stereo, col[0], col[1])
    R = {1: 80, 2: 290, 3: 520, 4: 740, 5: 960}
    c1, c2, c3, c4 = 30, 420, 850, 1260
    ctl = put(c2, R[1], 340, "ReservationController", ["REST and page controllers call", "book(request, idempotencyKey)"], "controller", BLU)
    svc = put(c2, R[2], 340, "ReservationService", ["book()  not transactional; translates", "DB errors into 409 / replay", "cancel()  @Transactional", "@PreAuthorize on every method"], "service", BLU)
    bt = put(c2, R[3], 340, "BookingTransaction", ["execute()  @Transactional: lock", "resource row, replay by key, validate,", "pre-check, saveAndFlush", "replayAfterRace()"], "component", BLU)
    av = put(c2, R[4], 340, "AvailabilityService", ["checkSlot(resourceId, interval, zone)", "AVAILABLE | OUTSIDE_OPERATING_HOURS", "| OVERLAPS_MAINTENANCE"], "service", BLU)
    rr = put(c1, R[3], 330, "ReservationRepository", ["countOverlapping(), countActiveForUser()", "findByUserIdAndIdempotencyKey()", "findByIdForUpdate()  PESSIMISTIC_WRITE"], "interface", GRY)
    sr = put(c1, R[4], 330, "ResourceRepository", ["findByIdForUpdate()  PESSIMISTIC_WRITE", "(the lock that serialises bookings)"], "interface", GRY)
    pr = put(c1, R[5], 330, "ReservationPolicyRepository", ["findById(resourceId)"], "interface", GRY)
    hk = put(c3, R[3], 330, "WaitlistHook", ["settle(resourceId)", "settleInNewTransaction(resourceId)"], "interface", AMB)
    hd = put(c3, R[4], 330, "ReservationHolds", ["place(), release(), confirm()", "isOccupied(), activeCount()", "(an OFFERED hold is a reservation)"], "component", BLU)
    wr = put(c3, R[5], 330, "WaitlistRepository", ["findQueueForUpdate()  FIFO:", "order by createdAt, id", "findDueOffersForUpdate()"], "interface", GRY)
    wk = put(c3, R[2], 330, "WaitlistWorker", ["@Scheduled sweep, default 30 s", "runOnce(): settleResource() for each", "resource that has work"], "component", GRN)
    ws = put(c4, R[1], 380, "WaitlistService", ["join(), accept(), decline(), cancel()", "translates errors after rollback"], "service", GRN)
    wo = put(c4, R[2], 380, "WaitlistOperations", ["each method @Transactional; locks the", "resource row first (same order as booking)", "join, accept, decline, cancel, settleResource"], "component", GRN)
    st = put(c4, R[3], 380, "WaitlistSettler", ["implements WaitlistHook", "settle() -> PromotionEngine.settle()", "settleInNewTransaction() -> operations"], "component", GRN)
    pe = put(c4, R[4], 380, "PromotionEngine", ["settle(): expire due offers, then walk the", "WAITING entries in FIFO order:", "offer / close / keep waiting", "validity(), close()"], "component", GRN)
    nt = put(c4, R[5], 380, "NotificationService", ["notify(userId, type, title, message, link)", "same transaction as the event"], "service", GRY)

    def cy(b): return b[1] + b[3] / 2
    def bot(b): return b[1] + b[3]
    A = dict(color=INK, sw=1.6, end="arrow")
    d.line([(c2 + 170, bot(ctl)), (c2 + 170, svc[1])], **A)
    d.line([(c2 + 170, bot(svc)), (c2 + 170, bt[1])], **A)
    d.line([(c2 + 170, bot(bt)), (c2 + 170, av[1])], **A)
    # BookingTransaction -> repositories (bus on the left)
    bus = 392
    d.line([(c2, cy(bt) + 24), (bus, cy(bt) + 24), (bus, cy(pr)), (c1 + 330, cy(pr))], **A)
    d.line([(bus, cy(sr)), (c1 + 330, cy(sr))], **A)
    d.line([(c2, cy(bt)), (c1 + 330, cy(rr))], **A)
    # BookingTransaction -> WaitlistHook
    d.line([(c2 + 340, cy(bt)), (c3, cy(hk))], color=AMBER_S, sw=2, end="arrow")
    d.text(c2 + 345, cy(bt) - 18, "settle()", 13, color=AMBER_S, bold=True)
    # Settler implements hook
    d.line([(c4, cy(st)), (c3 + 330, cy(hk))], color=INK, sw=1.6, end="tri", dash="6 4")
    d.text(c3 + 345, cy(hk) + 6, "implements", 12, color="#44546A")
    # settler -> engine / operations
    d.line([(c4 + 190, bot(st)), (c4 + 190, pe[1])], **A)
    d.line([(c4 + 190, st[1]), (c4 + 190, bot(wo))], **A)
    d.line([(c4 + 190, bot(ws)), (c4 + 190, wo[1])], **A)
    d.line([(c3 + 330, cy(wk)), (c4, cy(wk))], **A)
    # operations -> engine (right bus)
    d.line([(c4 + 380, cy(wo)), (1672, cy(wo)), (1672, cy(pe)), (c4 + 380, cy(pe))], **A)
    d.text(1586, cy(wo) + 68, "accept() / join() call", 12, color="#44546A", anchor="middle")
    d.text(1586, cy(wo) + 84, "engine.settle()", 12, color="#44546A", anchor="middle")
    # engine -> holds, notification, waitlist repository
    d.line([(c4, cy(pe)), (c3 + 330, cy(hd))], **A)
    d.line([(c4 + 300, bot(pe)), (c4 + 300, nt[1])], **A)
    gap = (bot(pe) + wr[1]) / 2 + 30
    d.line([(c4 + 60, bot(pe)), (c4 + 60, gap), (c3 + 165, gap), (c3 + 165, wr[1])], **A)
    d.text(1120, gap - 18, "reads the FIFO queue", 12, color="#44546A", anchor="middle")
    # legend
    d.rect(30, 1060, 20, 14, BLUE_F, BLUE_S); d.text(58, 1058, "reservation package", 13)
    d.rect(250, 1060, 20, 14, GREEN_F, GREEN_S); d.text(278, 1058, "waitlist package", 13)
    d.rect(440, 1060, 20, 14, GRAY_F, GRAY_S); d.text(468, 1058, "repository / other module", 13)
    d.rect(680, 1060, 20, 14, AMBER_F, AMBER_S); d.text(708, 1058, "public interface that decouples the two modules", 13)
    d.text(30, 1088, "Solid arrow: calls / uses.  Dashed hollow arrow: implements.  Only the main collaborations are drawn.", 13, color="#44546A")
    d.save(out)


if __name__ == "__main__":
    import sys
    build(sys.argv[1])
