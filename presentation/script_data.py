WPM = 145  # natural, unhurried presentation pace

R, G, L = "Rohandeep Singh", "Gulnaz Singh", "Lalramdina Zadeng"

SLIDES = [
    dict(n=1, title="SlotWise", who=R,
         say="Good morning, everyone. We are Rohandeep, Gulnaz and Lalramdina, and this is SlotWise: a platform that lets universities "
             "share labs, rooms and equipment without clashes or chaos. In the next five minutes we will show the problem, how SlotWise "
             "solves it, and what makes it reliable underneath.",
         transition="So, what goes wrong today?",
         extra="Supervisor: Nardeep Singh. Course UCS553 Enterprise Web Application, Thapar Institute of Engineering & Technology, Patiala."),
    dict(n=2, title="The Problem → Our Solution", who=R,
         say="Today, booking a shared room often means a paper register, a spreadsheet or a chat group. Requests are scattered. Two people "
             "can be promised the same slot. A cancelled slot is noticed late, and nobody can see what is really free. SlotWise replaces "
             "all of that with one shared calendar: bookings that cannot clash, a fair waiting list, and availability you can see at a glance.",
         transition="Let us see what that looks like for a user.",
         extra="Left panel: the four pains. Right panel: the matching SlotWise answer. No production claims."),
    dict(n=3, title="How SlotWise Works", who=R,
         say="A member browses the resources of their organization, checks the calendar, picks a time, and gets an instant confirmation. "
             "If that time is already taken, they can join a waitlist for exactly that slot. When someone cancels, SlotWise automatically "
             "offers the freed slot to the first person in line, who has ten minutes to accept. No phone calls, no chasing.",
         transition="Over to Gulnaz, to show what makes this dependable.",
         extra="All screens are real screenshots from a scratch run of the release-candidate build (24 Nov 2026). The ten-minute offer window is the default and is configurable."),
    dict(n=4, title="System Architecture", who=G,
         say="SlotWise is a modular monolith: one Spring Boot application written in Java, not a set of microservices. The browser gets pages "
             "rendered by Thymeleaf. Spring Security checks who you are and your role in each organization. Business rules sit in services, "
             "JPA and Hibernate talk to PostgreSQL, and the schema is versioned with Flyway. Because it is one application, a booking and "
             "a waitlist update can happen in a single transaction.",
         transition="That brings us to the hardest problem: double bookings.",
         extra="Diagram is Figure 2.1 of the report. Java 25, Spring Boot 4.2.0, PostgreSQL 17. Sessions are server-side and held in memory, so the application is designed to run as a single instance; multi-instance operation was not verified."),
    dict(n=5, title="The Engineering Highlight", who=G,
         say="Imagine Alice and Bob press book for the same room at the same moment. First, SlotWise locks that resource in the database, "
             "so their requests are handled one after the other. Then the booking runs as one transaction. And finally, PostgreSQL itself "
             "has an exclusion constraint on time ranges: it refuses any two active reservations that overlap, even if our own code had a bug. "
             "So Alice gets the slot, and Bob is told it is taken and can join the waitlist. When Alice cancels, the first person in the queue "
             "gets the offer automatically.",
         transition="Lalramdina will show this running.",
         extra="Constraint: ex_reservations_no_overlap (btree_gist, tstzrange, half-open interval). Tested earlier with 50 simultaneous requests against real PostgreSQL (recorded result, not re-run). Retries are made safe with idempotency keys."),
    dict(n=6, title="See It in Action", who=L,
         say="Here it is in the application. The calendar shows free, booked and maintenance time in the resource's own time zone. When Bob "
             "asks for Alice's slot, he gets a clear message instead of a double booking. And administrators see analytics, such as "
             "utilization and waitlist conversion, with a CSV export that contains no personal data.",
         transition="To make this realistic, we also built a demo for our own campus.",
         extra="Analytics figures on screen are from demonstration data on the scratch installation, not a real organization."),
    dict(n=7, title="Thapar University Demonstration", who=L,
         say="To make this realistic, we built a demonstration organization for Thapar Institute, with an interactive campus map. It has "
             "twenty-one markers, all in one clear white style, and sixteen of them are hostels. Each hostel opens two illustrative guest "
             "rooms. These rooms are demonstration inventory, not real hostel data. A guest-room request is only a simulation: it is saved "
             "by the ordinary reservation engine, but every page labels it as simulated, and no hostel office is contacted. The API says the "
             "same with a simulated flag and a display status, while the real status stays confirmed. Library rooms and lab names come from "
             "public pages; many counts are illustrative.",
         transition="So, what did we achieve?",
         extra="100 seeded resources (72 original + 28 added illustrative hostel guest rooms; Hostels I and N already had two each). 16 hostels: B, C, D, E, F, G, H, I, J, K, L, M, N, O, FRA, FRG. Hostel guest-room requests use the ordinary reservation engine and are stored as CONFIRMED; simulated and displayStatus are server-derived presentation/API metadata, not a separate status; a client that ignores them still sees CONFIRMED. No hostel-office approval integration exists. Public pages state 13 library discussion rooms and a seminar hall; the floor allocation and seminar-hall capacity are not independently verified. CSED public pages list 33 laboratories while only 5 programming labs are seeded. The seed is opt-in and off by default; the production profile forces it off."),
    dict(n=8, title="Results, Impact & Thank You", who=f"{L} (results) and {G} (closing)",
         say="In short: reservations are protected by the database itself, the waitlist runs automatically, each organization's data stays "
             "separate by role, and administrators get real usage analytics. On testing, we ran three hundred and ten unit tests and five "
             "hundred and forty-nine integration tests, with no failures and none skipped, under both Asia Kolkata and America New York "
             "time zones, plus one hundred and twelve browser checks at desktop and phone widths. Docker, Testcontainers and GitHub "
             "Actions were not run.",
         closing="We have not deployed to production; this is a verified prototype. SlotWise: smarter access to shared resources. Thank you, we are happy to take questions.",
         transition="",
         extra="Counts executed on 25 November 2026 on a copy of the final source: Maven 310 unit + 549 integration tests, 0 failures, 0 skipped, in each of Asia/Kolkata and America/New_York (integration tests ran against a disposable database in the local PostgreSQL 17, not Testcontainers); JavaScript 112/112 (calendar 37 and campus map 19 at each of two widths). Do not add the categories together. The production smoke script (25/25) is an earlier recorded result and was not re-run. Docker/Testcontainers and GitHub Actions were not run in this environment; the application is not deployed to production and multi-instance operation was not verified."),
]

for d in SLIDES:
    spoken = d["say"] + " " + d.get("closing", "") + " " + d["transition"]
    d["words"] = len(spoken.split())
    d["secs"] = round(d["words"] / WPM * 60)
    d["spoken"] = spoken.strip()
    if "closing" in d:
        d["say"] = d["say"] + " " + d["closing"]

if __name__ == "__main__":
    tot = 0
    for d in SLIDES:
        print(d["n"], d["who"], d["words"], "words", d["secs"], "s")
        tot += d["words"]
    print("total words", tot, "->", round(tot / WPM * 60), "s")
