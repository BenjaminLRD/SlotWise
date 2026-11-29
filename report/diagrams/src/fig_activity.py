from dg import *

LANES = [("Member", 20, 400), ("SlotWise application (one transaction)", 420, 640), ("PostgreSQL / outcome", 1080, 400)]


def lanes(d, H):
    for name, x, w in LANES:
        d.rect(x, 10, w, H - 20, "#FFFFFF", GRAY_S, 1.5, 6)
        d.rect(x, 10, w, 34, GRAY_F, GRAY_S, 1.5, 6)
        d.text(x + w / 2, 18, name, 16, True, anchor="middle")


def act(d, x, y, w, h, s, fill=BLUE_F, stroke=BLUE_S, size=15):
    d.rect(x, y, w, h, fill, stroke, 1.8, 14)
    d.box_text(x, y, w, h, s, size, pad=10)
    return (x, y, w, h)


def dec(d, cx, cy, w, h, s):
    d.diamond(cx, cy, w, h)
    d.box_text(cx - w * 0.33, cy - h * 0.33, w * 0.66, h * 0.66, s, 13, pad=0)


def start(d, x, y):
    d.ellipse(x, y, 10, 10, INK, INK)


def end(d, x, y):
    d.ellipse(x, y, 11, 11, "#FFFFFF", INK, 2)
    d.ellipse(x, y, 6, 6, INK, INK)


A = dict(color=INK, sw=1.6, end="arrow")


def lbl(d, x, y, s):
    d.text(x, y, s, 13, True, color="#44546A")


def booking(out):
    W, H = 1500, 1330
    d = D(W, H)
    lanes(d, 1170)
    cx = 740
    start(d, 210, 76)
    d.line([(210, 86), (210, 112)], **A)
    act(d, 60, 112, 300, 66, "Choose a resource, date and time; submit with an Idempotency-Key")
    d.line([(360, 145), (540, 145)], **A)
    act(d, 540, 112, 400, 66, "Authenticate (session cookie) and authorize: active member of the resource's organization")
    d.line([(cx, 178), (cx, 214)], **A)
    act(d, 540, 214, 400, 56, "BEGIN transaction; lock the resource row (SELECT ... FOR UPDATE)")
    act(d, 1100, 214, 360, 56, "Competing bookings of this resource wait for this lock", GRAY_F, GRAY_S, 14)
    d.line([(940, 242), (1100, 242)], color=GRAY_S, sw=1.4, dash="6 4", end="arrow")
    d.line([(cx, 270), (cx, 322)], **A)
    # decisions
    ys = [362, 482, 602]
    dec(d, cx, ys[0], 340, 80, "Idempotency-Key already used?")
    act(d, 1100, 334, 360, 60, "Same request: return the original reservation (replayed). Different request: 409", GREEN_F, GREEN_S, 13)
    d.line([(cx + 170, ys[0]), (1100, ys[0])], **A); lbl(d, cx + 180, ys[0] - 20, "yes")
    d.line([(cx, ys[0] + 40), (cx, ys[1] - 40)], **A); lbl(d, cx + 8, ys[0] + 44, "no")
    dec(d, cx, ys[1], 400, 90, "Resource ACTIVE and booking policy satisfied?")
    act(d, 1100, 450, 360, 64, "422 with a clear message: duration, slot grid, notice, advance limit or per-user limit", RED_F, RED_S, 13)
    d.line([(cx + 200, ys[1]), (1100, ys[1])], **A); lbl(d, cx + 210, ys[1] - 20, "no")
    d.line([(cx, ys[1] + 45), (cx, ys[2] - 40)], **A); lbl(d, cx + 8, ys[1] + 48, "yes")
    dec(d, cx, ys[2], 400, 80, "Inside opening hours and clear of maintenance?")
    act(d, 1100, 572, 360, 60, "422: outside the resource's operating hours / overlaps a maintenance period", RED_F, RED_S, 13)
    d.line([(cx + 200, ys[2]), (1100, ys[2])], **A); lbl(d, cx + 210, ys[2] - 20, "no")
    d.line([(cx, ys[2] + 40), (cx, 662)], **A); lbl(d, cx + 8, ys[2] + 36, "yes")
    act(d, 540, 662, 400, 62, "Settle the waitlist first: expire offers that ran out, offer freed time to the queue (same transaction)", BLUE_F, BLUE_S, 13)
    d.line([(cx, 724), (cx, 764)], **A)
    dec(d, cx, 806, 420, 84, "Overlaps a CONFIRMED or OFFERED reservation?")
    # yes -> member lane
    act(d, 60, 770, 300, 76, "Told: \"That time is no longer available\" (409). May join the FIFO waitlist for that exact time", RED_F, RED_S, 13)
    d.line([(cx - 210, 806), (360, 806)], **A); lbl(d, cx - 250, 786, "yes")
    d.line([(210, 846), (210, 872)], **A)
    act(d, 60, 872, 300, 60, "Join the waitlist: entry WAITING, queue position shown", BLUE_F, BLUE_S, 14)
    d.line([(210, 932), (210, 958)], **A)
    end(d, 210, 970)
    d.line([(cx, 848), (cx, 904)], **A); lbl(d, cx + 8, 856, "no")
    act(d, 540, 904, 400, 56, "INSERT reservation (status CONFIRMED); flush")
    act(d, 1100, 880, 360, 104, "The exclusion constraint ex_reservations_no_overlap (btree_gist, tstzrange) is the final guard: a violation rolls back and answers 409", PURPLE_F, PURPLE_S, 13)
    d.line([(940, 932), (1100, 932)], color=PURPLE_S, sw=1.5, dash="6 4", end="arrow")
    d.line([(cx, 960), (cx, 1020)], **A)
    act(d, 540, 1020, 400, 56, "COMMIT; redirect to the confirmation page")
    d.line([(540, 1048), (360, 1048)], **A)
    act(d, 60, 1020, 300, 56, "\"Your reservation is confirmed.\"", GREEN_F, GREEN_S, 14)
    d.line([(210, 1076), (210, 1106)], **A)
    end(d, 210, 1118)
    # notes
    d.text(30, 1195, "Reading the diagram", 14, True, color=GRAY_S)
    d.lines(30, 1218, ["Every database error rolls the whole transaction back before it reaches the caller.",
                       "Pre-checks give friendly messages; the database constraint is what guarantees no overlap.",
                       "Retrying with the same Idempotency-Key and request returns the original reservation."], 13, color="#44546A", lh=22)
    d.save(out)


def cancel(out):
    global LANES
    W, H = 1500, 1110
    old = LANES
    LANES = [("Member", 20, 400), ("SlotWise application (one transaction)", 420, 640), ("PostgreSQL state", 1080, 400)]
    d = D(W, H)
    lanes(d, 1090)
    LANES = old
    cx = 740
    start(d, 210, 76)
    d.line([(210, 86), (210, 112)], **A)
    act(d, 60, 112, 300, 62, "Cancel own reservation (optional reason)")
    d.line([(360, 143), (540, 143)], **A)
    act(d, 540, 112, 400, 62, "Lock the resource row, then the reservation row; check ownership and the cancellation cutoff (administrators are exempt)", BLUE_F, BLUE_S, 13)
    d.line([(cx, 174), (cx, 212)], **A)
    dec(d, cx, 254, 360, 84, "Before the cutoff (default 60 min)?")
    act(d, 60, 222, 300, 64, "422: reservations can only be cancelled until 60 minutes before they start", RED_F, RED_S, 13)
    d.line([(cx - 180, 254), (360, 254)], **A); lbl(d, cx - 220, 234, "no")
    d.line([(210, 286), (210, 320)], **A)
    end(d, 210, 332)
    d.line([(cx, 296), (cx, 346)], **A); lbl(d, cx + 8, 300, "yes")
    act(d, 540, 346, 400, 56, "Set status CANCELLED; the time is free; history is kept")
    act(d, 1100, 336, 360, 76, "reservations.status = CANCELLED: the row leaves the exclusion constraint, so the interval is bookable again", PURPLE_F, PURPLE_S, 13)
    d.line([(940, 374), (1100, 374)], color=PURPLE_S, sw=1.5, dash="6 4", end="arrow")
    d.line([(cx, 402), (cx, 446)], **A)
    act(d, 540, 446, 400, 70, "Promotion engine (same transaction): expire due offers, then walk the WAITING entries in FIFO order (createdAt, id)", GREEN_F, GREEN_S, 13)
    d.line([(cx, 516), (cx, 556)], **A)
    dec(d, cx, 600, 420, 88, "Entry valid and its whole interval free?")
    act(d, 1100, 566, 360, 80, "No: invalid entries are closed (EXPIRED / INELIGIBLE) and notified; blocked ones keep waiting; the next entry is judged", GRAY_F, GRAY_S, 13)
    d.line([(cx + 210, 600), (1100, 606)], **A); lbl(d, cx + 220, 580, "no")
    d.line([(cx, 644), (cx, 690)], **A); lbl(d, cx + 8, 648, "yes")
    act(d, 540, 690, 400, 80, "Insert an OFFERED hold (blocks the time, expires: default 10 min), mark the entry OFFERED, notify the user", GREEN_F, GREEN_S, 13)
    act(d, 1100, 690, 360, 80, "reservations row status = OFFERED with offer_expires_at; waitlist_entries.status = OFFERED", PURPLE_F, PURPLE_S, 13)
    d.line([(940, 730), (1100, 730)], color=PURPLE_S, sw=1.5, dash="6 4", end="arrow")
    d.line([(540, 730), (360, 730)], **A)
    act(d, 60, 690, 300, 80, "Notification: \"A time is offered to you\". Accept or decline before the offer expires", BLUE_F, BLUE_S, 13)
    d.line([(210, 770), (210, 850), (cx - 190, 850)], **A)
    dec(d, cx, 850, 380, 90, "Accepted before the offer expires?")
    act(d, 1100, 810, 360, 80, "Yes: the hold becomes CONFIRMED and the waitlist entry BOOKED, in one transaction", GREEN_F, GREEN_S, 13)
    d.line([(cx + 190, 850), (1100, 850)], **A); lbl(d, cx + 200, 828, "yes")
    d.line([(cx, 895), (cx, 950)], **A); lbl(d, cx + 8, 902, "no / declined / expired")
    act(d, 540, 950, 400, 70, "Hold released (entry CANCELLED or EXPIRED); the engine offers the time to the next eligible waiter", RED_F, RED_S, 13)
    d.save(out)


if __name__ == "__main__":
    import sys
    booking(sys.argv[1] + "_booking")
    cancel(sys.argv[1] + "_cancel")
