from dg import *

LH = 18


def table(d, x, y, w, name, cols, notes=(), fill=BLUE_F, stroke=BLUE_S):
    h = 32 + len(cols) * LH + 8 + (len(notes) * 16 + 8 if notes else 0)
    d.rect(x, y, w, h, fill, stroke, 2, 4)
    d.rect(x, y, w, 30, stroke, stroke, 2, 4)
    d.text(x + w / 2, y + 6, name, 16, True, anchor="middle", color="#FFFFFF")
    for i, (k, c) in enumerate(cols):
        yy = y + 36 + i * LH
        if k:
            d.text(x + 8, yy, k, 12, True, color=RED_S if k == "PK" else (AMBER_S if k.startswith("FK") else INK), kind="mono")
        d.text(x + 44, yy, c, 13, kind="mono")
    if notes:
        yy = y + 32 + len(cols) * LH + 8
        d.line([(x, yy - 3), (x + w, yy - 3)], stroke, 1)
        for i, n in enumerate(notes):
            d.text(x + 8, yy + 2 + i * 16, n, 11, color="#44546A", italic=True)
    return (x, y, w, h)


def build(out):
    W, H = 1700, 1260
    d = D(W, H)
    org = table(d, 30, 30, 360, "organizations", [("PK", "id uuid"), ("", "name varchar(120)"), ("UQ", "slug varchar(63)"), ("", "description varchar(1000)"), ("", "status  ACTIVE|SUSPENDED"), ("", "time_zone varchar(64)  [V6]"), ("", "created_at, updated_at")],
                ["CHECK slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'"])
    mem = table(d, 480, 30, 360, "organization_members", [("PK", "id uuid"), ("FK", "organization_id -> organizations"), ("FK", "user_id -> users"), ("", "role  USER|RESOURCE_MANAGER|ADMIN"), ("", "status  ACTIVE|INACTIVE"), ("", "created_at, updated_at")],
                ["UNIQUE (organization_id, user_id)", "partial index: active ADMINs"])
    usr = table(d, 930, 30, 340, "users", [("PK", "id uuid"), ("UQ", "email varchar(254)"), ("", "password_hash varchar(100)"), ("", "full_name varchar(100)"), ("", "status  ACTIVE|DISABLED"), ("", "created_at, updated_at")],
                ["email stored normalized (lower case)"])
    ntf = table(d, 1380, 30, 290, "notifications", [("PK", "id uuid"), ("FK", "user_id -> users"), ("", "type varchar(40)"), ("", "title, message, link"), ("", "created_at, read_at")],
                ["index: unread per user (partial)"], GRAY_F, GRAY_S)
    res = table(d, 30, 380, 360, "resources", [("PK", "id uuid"), ("FK", "organization_id -> organizations"), ("", "name varchar(120)"), ("", "category varchar(50), location"), ("", "capacity int  1..100000"), ("", "time_zone varchar(64)  IANA id"), ("", "status  ACTIVE|INACTIVE|"), ("", "        UNDER_MAINTENANCE")],
                ["UNIQUE (id, organization_id)", "UNIQUE (organization_id, lower(name))"], GREEN_F, GREEN_S)
    sch = table(d, 30, 650, 360, "resource_schedules", [("PK", "id uuid"), ("FK", "resource_id -> resources"), ("", "day_of_week 1..7 (ISO)"), ("", "opens_at, closes_at  time")],
                ["EXCLUDE USING gist: no overlapping intervals", "per resource and day"], GREEN_F, GREEN_S)
    mnt = table(d, 30, 850, 360, "resource_maintenance", [("PK", "id uuid"), ("FK", "resource_id -> resources"), ("", "starts_at, ends_at timestamptz"), ("", "reason varchar(500)"), ("", "cancelled_at timestamptz")],
                ["EXCLUDE USING gist (not cancelled):", "no overlapping maintenance"], GREEN_F, GREEN_S)
    pol = table(d, 30, 1060, 360, "reservation_policies", [("PK", "resource_id -> resources"), ("", "min/max_duration_minutes"), ("", "slot_minutes, max_advance_days"), ("", "min_notice_minutes"), ("", "cancellation_cutoff_minutes"), ("", "max_active_per_user")],
                [], GREEN_F, GREEN_S)
    asg = table(d, 480, 380, 360, "resource_manager_assignments", [("PK", "id uuid"), ("FK", "(resource_id, organization_id)"), ("FK", "(organization_id, user_id)"), ("", "assigned_by -> users (SET NULL)")],
                ["UNIQUE (resource_id, user_id)", "both composite FKs keep the row inside", "one organization"], GREEN_F, GREEN_S)
    rsv = table(d, 930, 380, 340, "reservations", [("PK", "id uuid"), ("FK", "(resource_id, organization_id)"), ("FK", "user_id -> users"), ("", "starts_at, ends_at timestamptz"), ("", "status CONFIRMED|OFFERED|CANCELLED"), ("", "offer_expires_at  [V5]"), ("", "idempotency_key varchar(100)"), ("", "request_fingerprint (SHA-256)"), ("", "cancelled_at, cancelled_by")],
                ["EXCLUDE USING gist (resource_id WITH =,", "  tstzrange(starts_at, ends_at,'[)') WITH &&)", "  WHERE status IN ('CONFIRMED','OFFERED')", "UNIQUE (user_id, idempotency_key)"], AMBER_F, AMBER_S)
    wle = table(d, 1380, 380, 290, "waitlist_entries", [("PK", "id uuid"), ("FK", "(resource_id, organization_id)"), ("FK", "user_id -> users"), ("", "starts_at, ends_at"), ("", "status WAITING|OFFERED|BOOKED|"), ("", "       EXPIRED|CANCELLED|INELIGIBLE"), ("FK", "reservation_id -> reservations"), ("", "offer_expires_at, closed_at"), ("", "close_reason, close_detail"), ("", "created_at  (FIFO order)")],
                ["CHECK ck_waitlist_state per status", "UNIQUE active (user,resource,interval)", "index: queue (resource,created_at,id)"], PURPLE_F, PURPLE_S)

    L = dict(color=INK, sw=1.6)
    def card(x, y, t, anchor="middle"):
        d.text(x, y, t, 13, True, anchor=anchor, color=RED_S)
    def bot(b): return b[1] + b[3]
    def right(b): return b[0] + b[2]
    # org - members - users - notifications
    d.line([(right(org), 120), (mem[0], 120)], **L); card(right(org) + 12, 98, "1"); card(mem[0] - 12, 98, "N")
    d.line([(right(mem), 120), (usr[0], 120)], **L); card(right(mem) + 12, 98, "N"); card(usr[0] - 12, 98, "1")
    d.line([(right(usr), 100), (ntf[0], 100)], **L); card(right(usr) + 12, 78, "1"); card(ntf[0] - 12, 78, "N")
    # organizations -> resources
    d.line([(210, bot(org)), (210, res[1])], **L); card(222, bot(org) + 6, "1", "start"); card(222, res[1] - 22, "N", "start")
    # members -> assignments
    d.line([(660, bot(mem)), (660, asg[1])], **L); card(672, bot(mem) + 6, "1", "start"); card(672, asg[1] - 22, "N", "start")
    d.text(760, bot(mem) + 30, "(organization_id, user_id)", 12, anchor="middle", color="#44546A")
    # resources -> assignments (straight)
    d.line([(right(res), 420), (asg[0], 420)], **L); card(right(res) + 12, 398, "1"); card(asg[0] - 12, 398, "N")
    # resources -> children (bus right of the left column)
    bx = 412
    d.line([(right(res), 470), (bx, 470), (bx, 1130)], **L)
    for tb, lab in ((sch, "N"), (mnt, "N"), (pol, "0..1")):
        yy = tb[1] + 50
        d.line([(bx, yy), (right(tb), yy)], **L)
        card(right(tb) + 8, yy - 22, lab, "start")
    card(right(res) + 8, 448, "1", "start")
    # resources -> reservations / waitlist (shared bus above the second row)
    d.line([(300, res[1]), (300, 346), (1030, 346), (1030, rsv[1])], **L)
    d.line([(1030, 346), (1500, 346), (1500, wle[1])], **L)
    card(312, 358, "1", "start"); card(1042, rsv[1] - 22, "N", "start"); card(1512, wle[1] - 22, "N", "start")
    # users -> reservations
    d.line([(1150, bot(usr)), (1150, rsv[1])], **L); card(1162, bot(usr) + 6, "1", "start"); card(1162, rsv[1] - 22, "N", "start")
    # reservations <-> waitlist (hold)
    d.line([(right(rsv), 600), (wle[0], 600)], **L); card(right(rsv) + 14, 578, "0..1"); card(wle[0] - 14, 578, "0..1")
    d.text((right(rsv) + wle[0]) / 2, 606, "hold", 12, anchor="middle", color="#44546A")
    d.rect(480, 740, 780, 150, "#FFFDF3", AMBER_S, 1.5, 6)
    d.text(496, 750, "Why overlapping bookings cannot exist", 15, True, color=AMBER_S)
    d.lines(496, 776, ["The EXCLUDE constraint on reservations is enforced by PostgreSQL inside every INSERT/UPDATE, even if the", "application has a bug. CONFIRMED and OFFERED rows both block the interval; CANCELLED rows are outside the",
                       "constraint, so cancelling frees the time at commit. The composite foreign keys (id, organization_id) make", "it impossible for a reservation, waitlist entry or assignment to name a resource of another organization."], 13, lh=21)
    d.rect(480, 930, 780, 110, "#F7F9FB", GRAY_S, 1.2, 6)
    d.text(496, 940, "Reading the diagram", 14, True, color=GRAY_S)
    d.lines(496, 962, ["1 / N / 0..1: parent side / many child rows / at most one. Every arrow is a FOREIGN KEY. Columns marked UQ are UNIQUE.", "waitlist_entries and reservations also reference users (user_id) and resources (composite key); the bus lines above", "the second row show those links once."], 12, color="#44546A", lh=19)
    d.save(out)


if __name__ == "__main__":
    import sys
    build(sys.argv[1])
