# SlotWise project report: completion note (24 November 2026)

## Deliverables (all in `E:\apps\Java project\report\`)
| File / folder | What it is |
|---|---|
| `SlotWise_Project_Report.docx` | The finished, editable report, built on the supplied template (cover page, border and logo kept). |
| `SlotWise_Project_Report.pdf` | PDF export of the same document, 68 pages. |
| `diagrams/png/`, `diagrams/svg/` | The 8 diagrams as 3x PNG and as vector SVG. |
| `diagrams/src/` | Python sources that generate each diagram (edit and re-run to change a figure). |
| `screenshots/` | The 33 real screenshots (JPG) captured from the application. |
| `work/` | Build scripts (`build.py`, `rb.py`, `content_*.py`), the template copy and the Word/PDF helper scripts. |

## Size and structure
* 68 PDF pages: cover; front matter i-vi (abstract, table of contents, list of figures, list of tables); body pages 1-61 (chapters 1-4, references, appendices A-C). About 15,000 words, 41 figures (8 diagrams, 33 screenshots), 16 tables, 13 code listings.
* Sections completed: Cover, Abstract, Table of Contents (Word fields, updated), Chapter 1 (1.1-1.4), Chapter 2 (2.1-2.6), Chapter 3 (3.1-3.8), Chapter 4 (4.1-4.4), References (23 entries), Appendix A (testing evidence), Appendix B (Thapar inventory: confirmed vs illustrative), Appendix C (manual capture checklist).

## Evidence still to be captured manually (not invented; see Appendix C)
1. Resource manager's own sign-in view; 2. student view of the Thapar map; 3. Swagger UI and a REST 409 response; 4. 375 px mobile layout; 5. maintenance-conflict message; 6. offer-expiry notification; 7. hostel "Simulated request" page; 8. Docker / Testcontainers / GitHub Actions runs.

## Things to know before submitting
* Screenshots come from a scratch run of the release-candidate build (not from production); the live demo was not touched.
* Cover: "Submitted to: Nardeep Singh" replaces the template's guide name; no designation was added because none was given. The template's "Computer Science [gap] Engineering Department" was completed as "Computer Science and Engineering Department".
* Test figures (309 unit, 521 integration, JS 35/35 and 13/13, smoke 25/25, loopback 47/47 and 47 + 1 failed) are quoted from the engineering handoff and kept as separate categories; none was re-run for this report. The Maven report files in `target/` (298 / 488) are from earlier partial runs and are not the source of those totals (stated in Appendix A).
* Reference URLs are canonical documentation pages; no access date is claimed for them because they were not re-opened. The four Thapar pages carry the research date 23 November 2026.
* Diagram text is small on the page (the PNGs are 3x resolution and the SVGs are vector, so they zoom cleanly in the PDF).

## Closure update (25 November 2026)
* The report (now 75 pages) was updated in place with the build scripts in `work/`: 21-marker white campus map and 16-hostel catalogue, 100 resources including 32 illustrative hostel guest rooms, the simulated guest-room request journey (presentation-only; stored status stays CONFIRMED), the API `simulated`/`displayStatus` fields, the shared pager and the Book-a-time button, regression protection, and the latest test evidence (310 unit + 549 integration, 0 failed/0 skipped, in each of Asia/Kolkata and America/New_York; JavaScript 112/112).
* New screenshots `screenshots/n01` to `n10` were captured on 25 November 2026 from the live application with read-only requests; nothing was created or cancelled.
* Test figures in Appendix A that were executed on 25 November are marked as such; the older recorded items (smoke 25/25, loopback 47/47, 47 + 1 failed) remain labelled as earlier results. Docker, Testcontainers and GitHub Actions remain unexecuted and are disclosed.
* `FINAL-HANDOFF.md` in the project root summarises the project for the viva.
