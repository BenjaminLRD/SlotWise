from dg import *


def build(out):
    W, H = 1500, 1080
    d = D(W, H)
    # --- clients ---------------------------------------------------------------------------
    d.rect(60, 30, 860, 110, BLUE_F, BLUE_S)
    d.text(490, 42, "Web browser (members, managers, administrators)", 22, True, anchor="middle")
    d.text(490, 76, "Thymeleaf-rendered pages  ·  Bootstrap 5.3.8 (webjar)  ·  calendar.js  ·  campus-map.js  ·  slotwise.js", 17, anchor="middle")
    d.text(490, 104, "Same-origin only: no CDN, no inline script (Content-Security-Policy)", 15, color="#44546A", anchor="middle")
    d.rect(980, 30, 460, 110, GRAY_F, GRAY_S)
    d.text(1210, 42, "REST clients / Swagger UI", 22, True, anchor="middle")
    d.text(1210, 78, "JSON under /api/v1  (springdoc OpenAPI,", 17, anchor="middle")
    d.text(1210, 102, "disabled by the prod profile)", 17, anchor="middle")
    # --- security chain --------------------------------------------------------------------
    d.rect(60, 190, 1380, 112, AMBER_F, AMBER_S)
    d.text(750, 200, "Spring Security filter chain  (com.slotwise.security)", 22, True, anchor="middle")
    d.text(750, 234, "server-side session cookie SLOTWISE_SESSION  ·  CSRF on every state-changing request  ·  BCrypt (strength 12)", 17, anchor="middle")
    d.text(750, 260, "LoginThrottle  ·  ActiveAccountFilter  ·  security headers (CSP, Referrer-Policy, Permissions-Policy)", 17, anchor="middle")
    d.line([(490, 140), (490, 190)], end="arrow")
    d.line([(1210, 140), (1210, 190)], end="arrow")
    # --- controllers -----------------------------------------------------------------------
    d.rect(60, 352, 680, 100, BLUE_F, BLUE_S)
    d.text(400, 362, "Page controllers  (com.slotwise.web)", 20, True, anchor="middle")
    d.text(400, 394, "Thymeleaf views, form binding, flash messages,", 16, anchor="middle")
    d.text(400, 416, "WebExceptionHandler (error page)", 16, anchor="middle")
    d.rect(760, 352, 680, 100, BLUE_F, BLUE_S)
    d.text(1100, 362, "REST controllers  (/api/v1/...)", 20, True, anchor="middle")
    d.text(1100, 394, "JSON DTOs, Bean Validation, Idempotency-Key header,", 16, anchor="middle")
    d.text(1100, 416, "ApiExceptionHandler (RFC 9457 problem documents)", 16, anchor="middle")
    d.line([(400, 302), (400, 352)], end="arrow")
    d.line([(1100, 302), (1100, 352)], end="arrow")
    # --- service layer ---------------------------------------------------------------------
    d.rect(60, 502, 1130, 290, GREEN_F, GREEN_S)
    d.text(625, 512, "Service layer  —  @Service / @Transactional / @PreAuthorize (orgAccess, resourceAccess)", 20, True, anchor="middle")
    mods = [("Identity", "users, registration,\npassword policy"), ("Organization", "organizations,\nmemberships, roles"),
            ("Resource", "resources, schedules,\nmaintenance, availability"), ("Reservation", "booking, cancellation,\npolicies, idempotency"),
            ("Waitlist", "FIFO queue, offers,\npromotion engine"), ("Notification", "in-app\nnotifications"),
            ("Analytics", "reports,\nCSV export"), ("Campus", "campus pages, map,\nopt-in Thapar seed")]
    bw, bh = 252, 100
    for i, (n, sub) in enumerate(mods):
        r, c = divmod(i, 4)
        x, y = 85 + c * (bw + 15), 548 + r * (bh + 16)
        d.rect(x, y, bw, bh, "#FFFFFF", GREEN_S, 1.5)
        d.text(x + bw / 2, y + 10, n, 18, True, anchor="middle")
        d.lines(x + bw / 2, y + 40, sub.split("\n"), 15, anchor="middle", lh=21)
    # --- common + worker -------------------------------------------------------------------
    d.rect(1230, 502, 210, 160, GRAY_F, GRAY_S)
    d.text(1335, 512, "Common", 20, True, anchor="middle")
    d.lines(1335, 544, ["ApplicationException", "family (400/404/409/422)", "ProductionSafetyCheck", "PageResponse, DatabaseErrors"], 14, anchor="middle", lh=22)
    d.rect(1230, 690, 210, 102, GRAY_F, GRAY_S)
    d.text(1335, 702, "WaitlistWorker", 18, True, anchor="middle")
    d.text(1335, 730, "@Scheduled sweep,", 14, anchor="middle")
    d.text(1335, 750, "every 30 s (default)", 14, anchor="middle")
    d.line([(1230, 741), (1190, 741)], color=GRAY_S, end="arrow", sw=1.5)
    d.line([(400, 452), (400, 502)], end="arrow")
    d.line([(1100, 452), (1100, 502)], end="arrow")
    # --- persistence -----------------------------------------------------------------------
    d.rect(60, 842, 780, 70, PURPLE_F, PURPLE_S)
    d.text(450, 852, "Spring Data JPA repositories  ·  Hibernate 7 (ddl-auto = validate)", 19, True, anchor="middle")
    d.text(450, 882, "pessimistic row locks (SELECT … FOR UPDATE)  ·  Specifications  ·  HikariCP", 16, anchor="middle")
    d.line([(450, 792), (450, 842)], end="arrow", start="arrow")
    d.rect(900, 842, 540, 70, PURPLE_F, PURPLE_S)
    d.text(1170, 852, "Flyway migrations V1 – V6 (run at start-up)", 19, True, anchor="middle")
    d.text(1170, 882, "owns the schema; Hibernate only verifies it", 16, anchor="middle")
    # --- database --------------------------------------------------------------------------
    d.rect(60, 972, 1380, 70, "#FFFFFF", PURPLE_S, 2.5)
    d.text(750, 982, "PostgreSQL 17  —  integrity enforced in the database", 20, True, anchor="middle", color=PURPLE_S)
    d.text(750, 1012, "exclusion constraint ex_reservations_no_overlap (btree_gist, tstzrange)  ·  CHECK / UNIQUE / composite foreign keys  ·  partial indexes", 15, anchor="middle")
    d.line([(450, 912), (450, 972)], end="arrow", start="arrow")
    d.line([(1170, 912), (1170, 972)], end="arrow")
    d.save(out)


if __name__ == "__main__":
    import sys
    build(sys.argv[1])
