from dg import *


def st(d, cx, cy, name, fill, stroke, w=170, h=50):
    d.rect(cx - w / 2, cy - h / 2, w, h, fill, stroke, 2, 24)
    d.text(cx, cy - 10, name, 16, True, anchor="middle")


def tag(d, x, y, s, size=12):
    w = max(text_width(l, size) for l in s.split("\n")) + 10
    n = len(s.split("\n"))
    d.rect(x - w / 2, y - 2, w, n * (size + 3) + 4, "#FFFFFF", "#FFFFFF", 0, 3)
    for i, l in enumerate(s.split("\n")):
        d.text(x, y + i * (size + 3), l, size, anchor="middle", color="#44546A")


def tr(d, pts, **kw):
    d.line(pts, color=INK, sw=1.7, end="arrow", **kw)


def build(out):
    W, H = 1850, 760
    d = D(W, H)
    d.text(640, 8, "WaitlistEntry.status", 19, True, anchor="middle", color=GREEN_S)
    d.text(1600, 8, "Reservation.status", 19, True, anchor="middle", color=BLUE_S)
    d.line([(1330, 20), (1330, 700)], GRAY_S, 1.2, dash="6 5")
    # nodes
    W_, O_ = (150, 300), (1130, 300)
    E_, C_, I_ = (640, 140), (640, 300), (640, 460)
    d.ellipse(40, 300, 9, 9, INK, INK)
    st(d, *W_, "WAITING", AMBER_F, AMBER_S)
    st(d, *O_, "OFFERED", GREEN_F, GREEN_S)
    st(d, 1130, 560, "BOOKED", GREEN_F, GREEN_S)
    st(d, *E_, "EXPIRED", GRAY_F, GRAY_S)
    st(d, *C_, "CANCELLED", GRAY_F, GRAY_S)
    st(d, *I_, "INELIGIBLE", RED_F, RED_S)
    tr(d, [(49, 300), (65, 300)])
    d.text(52, 268, "join()", 12, anchor="middle", color="#44546A")
    # WAITING -> OFFERED over the top
    tr(d, [(150, 275), (150, 60), (1130, 60), (1130, 275)])
    tag(d, 640, 44, "PromotionEngine: whole interval free and user within limit -> OFFERED hold + notification")
    # WAITING -> terminal states (fan)
    tr(d, [(225, 292), (555, 140)])
    tr(d, [(225, 300), (555, 300)])
    tr(d, [(225, 308), (555, 460)])
    tag(d, 350, 205, "start too soon or\npassed (START_PASSED)")
    tag(d, 380, 308, "cancel()")
    tag(d, 345, 400, "no longer valid\n(NO_LONGER_VALID)")
    # OFFERED -> terminal states (fan)
    tr(d, [(1055, 292), (725, 140)])
    tr(d, [(1055, 300), (725, 300)])
    tr(d, [(1055, 308), (725, 460)])
    tag(d, 930, 205, "offer ran out\n(OFFER_EXPIRED)")
    tag(d, 900, 308, "decline() / withdraw()")
    tag(d, 935, 400, "no longer valid at accept()\nor at the next settle")
    # OFFERED -> BOOKED
    tr(d, [(1130, 325), (1130, 535)])
    tag(d, 1190, 428, "accept() before\nthe offer expires")
    d.rect(40, 610, 1250, 120, "#FFFDF3", AMBER_S, 1.5, 6)
    d.text(56, 618, "Rules enforced by ck_waitlist_state (migration V5)", 15, True, color=AMBER_S)
    d.lines(56, 644, ["WAITING: no reservation, no offer expiry, not closed.  OFFERED: a hold reservation and an expiry, not closed.  BOOKED: a reservation and closed_at.",
                      "EXPIRED, CANCELLED and INELIGIBLE are terminal and always carry closed_at.  Entries are never deleted; FIFO order is (created_at, id).",
                      "A user cannot hold two active entries for the same resource and exact interval (partial unique index uq_waitlist_active_request)."], 13, lh=22)
    # reservation machine
    d.ellipse(1400, 140, 9, 9, INK, INK)
    st(d, 1610, 140, "OFFERED", AMBER_F, AMBER_S, 170)
    st(d, 1470, 380, "CONFIRMED", GREEN_F, GREEN_S, 170)
    st(d, 1720, 380, "CANCELLED", GRAY_F, GRAY_S, 170)
    d.ellipse(1400, 450, 9, 9, INK, INK)
    tr(d, [(1409, 140), (1525, 140)])
    tag(d, 1462, 106, "created by the\npromotion engine")
    tr(d, [(1409, 450), (1450, 405)])
    tag(d, 1400, 478, "created by book()")
    tr(d, [(1570, 165), (1500, 355)])
    tag(d, 1480, 244, "confirm()")
    tr(d, [(1650, 165), (1700, 355)])
    tag(d, 1730, 244, "release():\ndeclined / expired")
    tr(d, [(1555, 380), (1635, 380)])
    tag(d, 1595, 350, "cancel()")
    d.lines(1350, 520, ["An OFFERED hold blocks its interval", "exactly like a CONFIRMED reservation", "(exclusion constraint). CANCELLED", "rows block nothing."], 13, color="#44546A", lh=20)
    d.save(out)


if __name__ == "__main__":
    import sys
    build(sys.argv[1])
