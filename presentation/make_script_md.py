import os, sys
sys.path.insert(0, os.path.dirname(__file__))
from script_data import SLIDES, WPM, R, G, L

PAUSE = 3  # seconds allowed for the slide change between two slides


def secs(words):
    return words / WPM * 60


def mmss(s):
    s = round(s)
    return f"{s // 60}:{s % 60:02d}"


segments = []   # (slide n, title, who, text, words)
for d in SLIDES:
    if d["n"] == 8:
        segments.append((8, d["title"], L, d["say"].replace(" " + d["closing"], ""), None))
        segments.append((8, d["title"], G, d["closing"], None))
    else:
        text = d["say"] + (" " + d["transition"] if d["transition"] else "")
        segments.append((d["n"], d["title"], d["who"], text, None))

per_speaker = {R: 0.0, G: 0.0, L: 0.0}
slide_secs = {}
out = []
out.append("# SlotWise: 5-minute presentation, teleprompter script\n")
out.append("**Project:** SlotWise: Smart Resource Reservation & Queue Management Platform  \n"
           "**Presenters:** Rohandeep Singh (1024170087), Gulnaz Singh (1024170109), Lalramdina Zadeng (1024170084)  \n"
           "**Submitted to:** Nardeep Singh, Thapar Institute of Engineering & Technology, Patiala  \n"
           f"**Pace used for timing:** {WPM} words per minute (calm, natural delivery). Read it aloud once with a timer before the evaluation.\n")
out.append("---\n")

n_slides = 8
for d in SLIDES:
    n = d["n"]
    segs = [s for s in segments if s[0] == n]
    total = 0
    out.append(f"## Slide {n}: {d['title']}\n")
    for (_, _, who, text, _) in segs:
        w = len(text.split())
        sec = secs(w)
        total += sec
        for key in (R, G, L):
            if who.startswith(key.split()[0]):
                per_speaker[key] += sec
        out.append(f"**Presenter:** {who}  \n**Estimated speaking time:** {mmss(sec)} ({w} words)\n")
        out.append("> " + text + "\n")
    tr = d["transition"]
    if tr:
        out.append(f"*Transition into the next slide (already included above):* \"{tr}\"\n")
    else:
        out.append("*End of presentation: stay on this slide for questions.*\n")
    slide_secs[n] = total
    if d.get("extra"):
        out.append(f"*Speaker reminder (do not read out):* {d['extra']}\n")
    out.append("---\n")

spoken_total = sum(slide_secs.values())
with_pauses = spoken_total + PAUSE * (n_slides - 1)
out.append("## Timing summary\n")
out.append("| Slide | Presenter | Speaking time |\n|---|---|---|")
for d in SLIDES:
    out.append(f"| {d['n']} | {d['who']} | {mmss(slide_secs[d['n']])} |")
out.append(f"\n**Total speaking time:** {mmss(spoken_total)}  \n"
           f"**With {PAUSE} seconds for each of the 7 slide changes:** {mmss(with_pauses)}  \n"
           f"**Limit:** 5:00. Margin: about {mmss(300 - with_pauses)}.\n")
out.append("### Speaking share\n")
out.append("| Presenter | Slides | Speaking time |\n|---|---|---|")
out.append(f"| {R} | 1, 2, 3 (introduction, problem, user journey) | {mmss(per_speaker[R])} |")
out.append(f"| {G} | 4, 5 and the closing words of 8 (architecture, engineering highlight, close) | {mmss(per_speaker[G])} |")
out.append(f"| {L} | 6, 7 and the results part of 8 (demo, Thapar campus, results) | {mmss(per_speaker[L])} |")
out.append("\nEach person speaks one coherent block; the only mid-slide hand-over is on the final slide, from the results to the closing words.\n")
out.append("## Honesty checklist (what we do and do not claim)\n")
HONESTY = [
    "- SlotWise is a **modular monolith**, not microservices; it is **not deployed to production**.",
    "- Test figures are **separate categories** and are never added together: **310 unit and 549 integration tests, 0 failures and 0 skipped, in each of Asia/Kolkata and America/New_York** (executed 25 November 2026 against a disposable local PostgreSQL database, not Testcontainers), and **112/112 browser JavaScript checks** (calendar 37 and campus map 19, at each of two widths). The production-profile smoke test (25/25) is an earlier recorded result and was not re-run for the final release.",
    "- If asked about deployments: each release was rehearsed on a scratch restore of a fresh cold backup, then the live database was compared row by row (0 differences); live checks were read-only.",
    "- Docker/Testcontainers and GitHub Actions were **not run** in our environment; multi-instance operation was **not verified**.",
    "- The Thapar organization is a **demonstration**, not an official university system. Public pages confirm 13 library discussion rooms, a seminar hall and named CSED labs; library seats, ELC rooms and the **32 hostel guest rooms (two in each of 16 hostels) are illustrative**. A guest-room request is a **simulation**: it uses the ordinary reservation engine (stored as CONFIRMED), the interface and API label it simulated, and no hostel office is contacted or approves anything.",
]
out.append("\n".join(HONESTY) + "\n")
out.append("## Likely questions (short answers)\n")
out.append("- **Why a monolith?** Booking and waitlist changes must succeed or fail together; one process and one database transaction makes that simple and reliable.\n"
           "- **What if two people click at the same millisecond?** The resource row is locked, and PostgreSQL's exclusion constraint refuses any overlap; only one booking is saved.\n"
           "- **Does the waitlist survive a restart?** Yes. The queue is stored in the database and a background sweep releases expired offers.\n"
           "- **Is the Thapar data real?** Only what public pages confirm; the rest is clearly marked illustrative.\n"
           "- **Can a student really book a hostel guest room?** No. The 32 guest rooms are illustrative demo inventory. A request is a simulation: it is saved by the ordinary reservation engine as CONFIRMED so that conflict protection can be shown, but every page and the API (simulated, displayStatus) say it is simulated, and no hostel office is contacted.\n"
           "- **Why does the API still say CONFIRMED?** The stored status drives conflict protection and is unchanged; simulated and displayStatus are extra, server-derived fields. A client that ignores them still sees CONFIRMED.\n")
open(os.path.join(os.path.dirname(__file__), "TELEPROMPTER-SCRIPT.md"), "w", encoding="utf-8").write("\n".join(out))
print("total", mmss(spoken_total), "with pauses", mmss(with_pauses))
for k, v in per_speaker.items():
    print(k, mmss(v))
