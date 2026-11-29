from dg import *


def actor(d, x, y, label, sub):
    d.ellipse(x, y, 16, 16, "#FFFFFF", INK, 2.5)
    d.line([(x, y + 16), (x, y + 62)], INK, 2.5)
    d.line([(x - 28, y + 32), (x + 28, y + 32)], INK, 2.5)
    d.line([(x, y + 62), (x - 22, y + 100)], INK, 2.5)
    d.line([(x, y + 62), (x + 22, y + 100)], INK, 2.5)
    d.text(x, y + 108, label, 17, True, anchor="middle")
    d.text(x, y + 130, sub, 14, color="#44546A", anchor="middle")


def uc(d, cx, cy, s, fill=BLUE_F, stroke=BLUE_S, rx=250, ry=21):
    d.ellipse(cx, cy, rx, ry, fill, stroke, 1.8)
    ls = wrap(s, rx * 1.75, 15)
    lh = 19
    y0 = cy - len(ls) * lh / 2
    for i, l in enumerate(ls):
        d.text(cx, y0 + i * lh + 2, l, 15, anchor="middle")


def build(out):
    W, H = 1150, 1290
    d = D(W, H)
    d.rect(260, 20, 860, 1250, "#FCFDFE", GRAY_S, 2, 10)
    d.text(690, 30, "SlotWise (within one organization)", 21, True, anchor="middle", color=GRAY_S)
    cx = 690
    groups = [
        ("Member use cases (every active member; managers and administrators inherit them)", BLUE_S, BLUE_F, 104, [
            "Register / sign in / sign out", "Browse resources and filters", "View availability and calendar", "Book a reservation",
            "Cancel own reservation", "Join a waitlist for a taken time", "Accept or decline a waitlist offer",
            "Read notifications", "View campus facilities and map"], (110, 250)),
        ("Resource manager use cases (only for resources the manager is assigned to)", GREEN_S, GREEN_F, 590, [
            "Edit weekly schedule of a managed resource", "Schedule and cancel maintenance periods",
            "View reservations and waitlist of a managed resource", "View analytics of managed resources"], (110, 600)),
        ("Administrator use cases (whole organization)", AMBER_S, AMBER_F, 850, [
            "Manage members and roles", "Create resources and change their status", "Assign resource managers",
            "Configure the reservation policy", "Organization analytics and CSV export",
            "Cancel any reservation (no cutoff)"], (110, 940)),
    ]
    labels = [("Member", "role USER"), ("Resource manager", "role RESOURCE_MANAGER"), ("Administrator", "role ADMIN")]
    for (title, sc, fc, y0, items, (ax, ay)), (ln, ls) in zip(groups, labels):
        d.text(cx, y0 - 38, title, 15, True, anchor="middle", color=sc)
        actor(d, ax, ay, ln, ls)
        for k, it in enumerate(items):
            y = y0 + k * 52
            uc(d, cx, y, it, fc, sc, rx=250, ry=21)
            d.line([(ax + 30, ay + 32), (cx - 250 + 8, y)], GRAY_S, 1.2)
    d.line([(110, 930 - 8), (110, 760)], INK, 2, end="tri")
    d.text(122, 840, "is a", 13, color="#44546A", italic=True)
    d.line([(110, 600 - 8), (110, 412)], INK, 2, end="tri")
    d.text(122, 500, "is a", 13, color="#44546A", italic=True)
    d.line([(285, 1243), (345, 1243)], GRAY_S, 1.3)
    d.text(355, 1234, "association", 13, color="#44546A")
    d.line([(460, 1243), (520, 1243)], INK, 2, end="tri")
    d.text(535, 1234, "generalisation (a higher role may do what a lower role may)", 13, color="#44546A")
    d.save(out)


if __name__ == "__main__":
    import sys
    build(sys.argv[1])
