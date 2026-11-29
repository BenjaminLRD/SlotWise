/*
 * SlotWise booking calendar. One small script, no dependencies, no external requests.
 *
 * Data: GET /api/v1/resources/{id}/calendar (a whole week in one call) and GET .../reservation-policy.
 * Booking: POST /api/v1/reservations with an Idempotency-Key, i.e. the existing booking engine; the server decides.
 *
 * Time: nothing here uses the browser's time zone and nothing parses a local date-time string. Dates are plain
 * "YYYY-MM-DD" strings and every position and label comes from numbers the server computed in the resource's zone:
 *   - wall-clock minutes (what a clock on the wall shows) for drawing and labels,
 *   - elapsed minutes since the start of the local day (real time) for arithmetic,
 *   - the day's exact start Instant, so  instant = day.startsAt + elapsed minutes.
 * A daylight-saving day (23 or 25 hours) is described by one object, dstChange{type, atOffset, shiftMinutes}:
 *   GAP     the clock jumps forward at elapsed atOffset: shiftMinutes of wall time do not exist;
 *   OVERLAP the clock jumps back at elapsed atOffset: the wall hour [atWall - shift, atWall) happens TWICE.
 * Every selectable time therefore carries its elapsed minute (its identity), its wall label, its UTC offset and, in a
 * repeated hour, its occurrence (lane 0 = first pass, lane 1 = second pass). The grid draws the two passes side by side.
 * A booking sends exact instants, so the two occurrences of an ambiguous local time can never be confused.
 */
(function () {
    'use strict';

    var MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
    var DOW = { MONDAY: 'Monday', TUESDAY: 'Tuesday', WEDNESDAY: 'Wednesday', THURSDAY: 'Thursday', FRIDAY: 'Friday', SATURDAY: 'Saturday', SUNDAY: 'Sunday' };
    var MIN_DATE = '2000-01-01';
    var MAX_DATE = '2100-12-30';

    // ================================================================ pure helpers (exported for the spec page)

    function pad(n) { return (n < 10 ? '0' : '') + n; }

    function parseDate(s) {
        var m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(s || '');
        if (!m) { return null; }
        var y = +m[1], mo = +m[2], d = +m[3];
        var t = new Date(Date.UTC(y, mo - 1, d));
        return t.getUTCFullYear() === y && t.getUTCMonth() === mo - 1 && t.getUTCDate() === d ? { y: y, m: mo, d: d } : null;
    }

    function fmt(t) { return t.getUTCFullYear() + '-' + pad(t.getUTCMonth() + 1) + '-' + pad(t.getUTCDate()); }

    function addDays(s, n) {
        var p = parseDate(s);
        return fmt(new Date(Date.UTC(p.y, p.m - 1, p.d + n)));
    }

    /** The Monday of the week containing the date. */
    function weekStart(s) {
        var p = parseDate(s);
        var dow = new Date(Date.UTC(p.y, p.m - 1, p.d)).getUTCDay(); // 0 = Sunday
        return addDays(s, -((dow + 6) % 7));
    }

    function inRange(s) { return !!parseDate(s) && s >= MIN_DATE && s <= MAX_DATE; }

    function clock(minute) {
        var m = ((minute % 1440) + 1440) % 1440;
        return pad(Math.floor(m / 60)) + ':' + pad(m % 60);
    }

    function longDate(s, dowName) {
        var p = parseDate(s);
        return (dowName ? DOW[dowName] + ' ' : '') + p.d + ' ' + MONTHS[p.m - 1] + ' ' + p.y;
    }

    function rangeLabel(from, to) {
        var a = parseDate(from), b = parseDate(to);
        var left = a.d + ' ' + MONTHS[a.m - 1].slice(0, 3) + (a.y !== b.y ? ' ' + a.y : '');
        return left + ' – ' + b.d + ' ' + MONTHS[b.m - 1].slice(0, 3) + ' ' + b.y;
    }

    function duration(min) {
        var h = Math.floor(min / 60), m = min % 60;
        return (h ? h + ' h' : '') + (h && m ? ' ' : '') + (m ? m + ' min' : '');
    }

    /** Wall-clock minute shown at an elapsed minute of the local day (the clock jumps on a daylight-saving day). */
    function elapsedToWall(day, e) {
        var wall = day.startWallMinute + e;
        var c = day.dstChange;
        if (c && e >= c.atOffset) { wall += c.type === 'GAP' ? c.shiftMinutes : -c.shiftMinutes; }
        return wall;
    }

    /** Wall minute at which an interval ENDING at elapsed e stops (the end of its last minute). */
    function wallEnd(day, e) { return elapsedToWall(day, e - 1) + 1; }

    /**
     * Elapsed minute of a wall minute, or null if that time does not exist (inside the spring-forward gap).
     * In a repeated hour this returns the FIRST occurrence; the calendar never uses it to identify a slot, it is kept
     * for the documented "ambiguous time = first occurrence" rule and for the spec page.
     */
    function wallToElapsed(day, wall) {
        var rel = wall - day.startWallMinute;
        var c = day.dstChange;
        if (!c) { return rel; }
        if (c.type === 'GAP') {
            if (rel >= c.atOffset + c.shiftMinutes) { return rel - c.shiftMinutes; }
            return rel >= c.atOffset ? null : rel;
        }
        return rel < c.atOffset ? rel : rel + c.shiftMinutes;
    }

    /** UTC offset ("+02:00") in force at an elapsed minute. */
    function offsetAt(day, e) {
        var c = day.dstChange;
        return c && e >= c.atOffset ? day.endOffset : day.startOffset;
    }

    /** 0 or 1 when the elapsed minute lies in the repeated hour (first or second pass), otherwise null. */
    function occurrence(day, e) {
        var c = day.dstChange;
        if (!c || c.type !== 'OVERLAP') { return null; }
        if (e >= c.atOffset - c.shiftMinutes && e < c.atOffset) { return 0; }
        if (e >= c.atOffset && e < c.atOffset + c.shiftMinutes) { return 1; }
        return null;
    }

    /** "02:30" on an ordinary day; "02:30 UTC+01:00" on a daylight-saving day, where the offset disambiguates. */
    function stamp(day, e) {
        var t = clock(elapsedToWall(day, e));
        return day.dstChange ? t + ' UTC' + offsetAt(day, e) : t;
    }

    /**
     * Splits an elapsed interval [s, e) into drawable pieces. Outside a repeated hour there is one piece; inside it the
     * first pass (lane 0) and the second pass (lane 1) are separate pieces, because they share the same wall minutes.
     * @returns [{s, e, lane, w0, w1}]  elapsed bounds, lane (null | 0 | 1) and wall bounds
     */
    function pieces(day, s, e) {
        var c = day.dstChange, edges, out = [];
        if (c && c.type === 'OVERLAP') {
            var b1 = c.atOffset - c.shiftMinutes, b2 = c.atOffset, b3 = c.atOffset + c.shiftMinutes;
            edges = [[-Infinity, b1, null], [b1, b2, 0], [b2, b3, 1], [b3, Infinity, null]];
        } else {
            edges = [[-Infinity, Infinity, null]];
        }
        edges.forEach(function (edge) {
            var lo = Math.max(s, edge[0]), hi = Math.min(e, edge[1]);
            if (hi > lo) { out.push({ s: lo, e: hi, lane: edge[2], w0: elapsedToWall(day, lo), w1: wallEnd(day, hi) }); }
        });
        return out;
    }

    /** Start times are multiples of the policy slot; the grid draws them at least 15 minutes apart. */
    function gridStep(slot) { return slot >= 15 ? slot : Math.ceil(15 / slot) * slot; }

    /** Longest bookable duration (a multiple of the slot) from an elapsed start inside an available segment. */
    function maxDuration(seg, startElapsed, policy) {
        var room = Math.min(policy.maxDurationMinutes, seg.endOffset - startElapsed);
        return Math.floor(room / policy.slotMinutes) * policy.slotMinutes;
    }

    function durationOptions(min, max, slot) {
        var step = slot;
        while ((max - min) / step > 47) { step += slot; }
        var out = [];
        for (var d = min; d <= max; d += step) { out.push(d); }
        if (out.length && out[out.length - 1] !== max && max - out[out.length - 1] < step && (max - min) % slot === 0) { out.push(max); }
        return out;
    }

    /**
     * The start times a user can pick inside one available segment of a day, in chronological order. Each time is
     * identified by its ELAPSED minute, never by its wall label, so the two passes of a repeated hour stay distinct.
     * @returns [{wall, elapsed, ms, bookable, reason, lane, offset}]
     *          reason: null when bookable, else 'past' | 'soon' (inside the minimum notice) | 'far' (beyond the window)
     */
    function slotsFor(day, seg, policy, nowMs) {
        var step = gridStep(policy.slotMinutes);
        var soon = nowMs + policy.minNoticeMinutes * 60000;
        var far = nowMs + policy.maxAdvanceDays * 86400000;
        var dayStart = Date.parse(day.startsAt);
        var out = [];
        for (var e = seg.startOffset; e + policy.minDurationMinutes <= seg.endOffset; e++) {
            var wall = elapsedToWall(day, e);
            if (wall % step !== 0) { continue; }
            var ms = dayStart + e * 60000;
            var reason = ms < nowMs ? 'past' : ms < soon ? 'soon' : ms > far ? 'far' : null;
            out.push({ wall: wall, elapsed: e, ms: ms, bookable: reason === null, reason: reason, lane: occurrence(day, e), offset: offsetAt(day, e) });
        }
        return out;
    }

    function isoInstant(ms) { return new Date(ms).toISOString().replace('.000Z', 'Z'); }

    function newKey() {
        if (window.crypto && window.crypto.randomUUID) { return window.crypto.randomUUID(); }
        var s = '';
        for (var i = 0; i < 32; i++) { s += Math.floor(Math.random() * 16).toString(16); }
        return 'cal-' + s;
    }

    var REASONS = { past: 'in the past', soon: 'too soon (minimum notice)', far: 'beyond the booking window' };

    // ================================================================ the calendar widget

    /**
     * @param root the #sw-cal element
     * @param deps optional test seams: fetch, assign(url), matchMedia(query), history (false to skip), newKey
     */
    function mount(root, deps) {
        deps = deps || {};
        var doFetch = deps.fetch || function (u, o) { return window.fetch(u, o); };
        var navigate = deps.assign || function (u) { window.location.assign(u); };
        var media = deps.matchMedia || function (q) { return window.matchMedia(q); };
        var makeKey = deps.newKey || newKey;

        function q(name) { return root.querySelector('[data-cal="' + name + '"]'); }
        var el = {
            range: q('range'), zone: q('zone'), dst: q('dst'), banner: q('banner'), tabs: q('tabs'), wrap: q('gridwrap'),
            grid: q('grid'), state: q('state'), panel: q('panel'), hint: q('hint'), summary: q('summary'), policy: q('policy'),
            duration: q('duration'), message: q('message'), confirm: q('confirm'), jump: q('jump'), date: q('date'),
            live: q('live'), sumDate: q('sum-date'), sumStart: q('sum-start'), sumEnd: q('sum-end'), sumZone: q('sum-zone'),
            sumResource: q('sum-resource'), jumpError: q('jump-error')
        };
        var cfg = {
            calendarUrl: root.dataset.calendarUrl, policyUrl: root.dataset.policyUrl, bookUrl: root.dataset.bookUrl,
            confirmUrl: root.dataset.confirmUrl, resourceId: root.dataset.resourceId, resourceName: root.dataset.resourceName,
            csrf: root.dataset.csrf, csrfHeader: root.dataset.csrfHeader, simulated: root.dataset.simulated === 'true'
        };
        // wording only: a simulated facility's submission is a "request", an ordinary one a "booking" (the request contract is the same)
        function noun() { return cfg.simulated ? 'request' : 'booking'; }
        var state = { from: null, data: null, policy: null, sel: null, focus: 0, request: 0, submitting: false, pending: null };
        var narrow = media('(max-width: 991.98px)');

        function make(tag, cls, text) {
            var node = document.createElement(tag);
            if (cls) { node.className = cls; }
            if (text !== undefined) { node.textContent = text; }
            return node;
        }
        function setText(node, text) { if (node) { node.textContent = text; } }
        function announce(text) { el.live.textContent = ''; el.live.textContent = text; }
        function track(promise) { state.pending = promise; return promise; }

        // ---- loading ----------------------------------------------------------------------------------------

        function showState(kind, text, actionLabel, action) {
            el.state.hidden = !kind;
            el.state.className = 'sw-cal-state' + (kind ? ' is-' + kind : '');
            el.state.setAttribute('role', kind === 'error' ? 'alert' : 'status');
            el.state.textContent = '';
            if (!kind) { return; }
            if (kind === 'loading') { el.state.appendChild(make('span', 'sw-cal-spinner')); }
            el.state.appendChild(make('span', 'sw-cal-state-text', text));
            if (action) {
                var button = make('button', 'btn btn-sm btn-outline-secondary', actionLabel);
                button.type = 'button';
                button.addEventListener('click', action);
                el.state.appendChild(button);
            }
        }

        function problem(status, body) {
            if (status === 401 || status === 403) { return 'Your session has ended or you no longer have access to this resource. Please sign in again.'; }
            if (status === 404) { return 'This resource is no longer available.'; }
            if (status === 400 && body && body.detail) { return body.detail; }
            return 'The calendar could not be loaded. Check your connection and try again.';
        }

        function getJson(url) {
            return doFetch(url, { credentials: 'same-origin', headers: { Accept: 'application/json' } }).then(function (r) {
                return r.json().catch(function () { return null; }).then(function (body) {
                    if (!r.ok) { var e = new Error('http'); e.status = r.status; e.body = body; throw e; }
                    return body;
                });
            });
        }

        function load() {
            var ticket = ++state.request;
            el.wrap.setAttribute('aria-busy', 'true');
            showState('loading', 'Loading availability…');
            setText(el.range, rangeLabel(state.from, addDays(state.from, 6)));
            el.date.value = state.from;
            return track(Promise.all([
                getJson(cfg.calendarUrl + '?from=' + state.from + '&days=7'),
                getJson(cfg.policyUrl)
            ]).then(function (results) {
                if (ticket !== state.request) { return; } // a newer request replaced this one
                state.data = results[0];
                state.policy = results[1];
                el.wrap.setAttribute('aria-busy', 'false');
                showState(null);
                render();
                announceWeek();
            }).catch(function (err) {
                if (ticket !== state.request) { return; }
                el.wrap.setAttribute('aria-busy', 'false');
                el.grid.hidden = true; // never leave a stale week on screen as if it were current
                el.tabs.textContent = '';
                showBanner(null);
                showState('error', problem(err.status, err.body), 'Try again', function () { load(); });
            }));
        }

        function go(date) {
            if (!inRange(date)) { showJumpError('Pick a date between 2000-01-01 and 2100-12-30.'); return Promise.resolve(); }
            showJumpError('');
            var start = weekStart(date);
            state.focus = Math.round((Date.parse(date) - Date.parse(start)) / 86400000);
            if (start !== state.from) { state.sel = null; }
            state.from = start;
            if (deps.history !== false) {
                try { history.replaceState(null, '', location.pathname + '?date=' + date); } catch (ignored) { /* optional */ }
            }
            return load();
        }

        function showJumpError(text) {
            el.jumpError.textContent = text;
            el.jumpError.hidden = !text;
            el.date.setAttribute('aria-invalid', text ? 'true' : 'false');
        }

        // ---- rendering --------------------------------------------------------------------------------------

        function axisRange(days) {
            var lo = Infinity, hi = -Infinity;
            days.forEach(function (d) {
                d.operating.forEach(function (s) { lo = Math.min(lo, s.startMinute); hi = Math.max(hi, s.endMinute); });
            });
            if (lo === Infinity) { return null; }
            var start = Math.floor(lo / 60) * 60, end = Math.ceil(hi / 60) * 60;
            if (end - start < 240) { end = Math.min(1440, start + 240); }
            return { start: start, end: end };
        }

        /** Pixels per minute: comfortable (>= 44 px per start time) on phones, compact on desktop. */
        function scale(axis) {
            var step = gridStep(state.policy.slotMinutes);
            if (narrow.matches) { return Math.max(1.55, 46 / step); }
            return (axis.end - axis.start) > 14 * 60 ? 0.62 : 0.85;
        }

        function render() {
            var data = state.data;
            var axis = axisRange(data.days);
            var nowMs = Date.parse(data.serverNow);
            renderToolbar(data);
            el.grid.textContent = '';
            el.tabs.textContent = '';
            if (state.focus < 0 || state.focus >= data.days.length) { state.focus = 0; }

            data.days.forEach(function (day, i) {
                var tab = make('button', 'sw-cal-daytab' + (i === state.focus ? ' is-active' : ''));
                tab.type = 'button';
                tab.setAttribute('aria-pressed', i === state.focus ? 'true' : 'false');
                tab.appendChild(make('span', 'dow', DOW[day.dayOfWeek].slice(0, 3)));
                tab.appendChild(make('span', 'num', String(parseDate(day.date).d)));
                tab.setAttribute('aria-label', longDate(day.date, day.dayOfWeek) + (day.closed ? ', closed' : ''));
                tab.addEventListener('click', function () {
                    state.focus = i;
                    applyFocus();
                    announce('Showing ' + longDate(day.date, day.dayOfWeek) + ', ' + countOffers(day, nowMs) + ' bookable times.');
                });
                el.tabs.appendChild(tab);
            });

            if (!axis) {
                el.grid.hidden = true;
                showBanner(null);
                showState('empty', 'No opening hours this week (' + rangeLabel(data.days[0].date, data.days[6].date) + '). Nothing is available and nothing can be booked.',
                    'Next week →', function () { go(addDays(state.from, 7)); });
                renderPanel();
                return;
            }
            el.grid.hidden = false;
            var px = scale(axis);
            el.grid.style.setProperty('--cal-height', ((axis.end - axis.start) * px) + 'px');
            el.grid.style.setProperty('--cal-hour', (60 * px) + 'px');
            el.grid.appendChild(renderAxis(axis, px));

            var anyOffer = false, roving = null, pressed = null;
            data.days.forEach(function (day, i) {
                var column = make('div', 'sw-cal-day' + (i === state.focus ? ' is-focus' : '') + (day.closed ? ' is-closed' : '') + (day.dstChange ? ' is-dst' : ''));
                var offers = countOffers(day, nowMs);
                column.setAttribute('role', 'group');
                column.setAttribute('aria-label', longDate(day.date, day.dayOfWeek) + ', ' + (day.closed ? 'closed' : offers + ' bookable times'));
                column.appendChild(renderHead(day, data));
                var body = make('div', 'sw-cal-body');
                column.appendChild(body);

                day.operating.forEach(function (s) { addBlock(body, day, 'sw-cal-open', s, axis, px); });
                renderTransition(body, day, axis, px);
                day.maintenance.forEach(function (s) { addBlock(body, day, 'sw-cal-maint', s, axis, px, s.reason ? 'Maintenance: ' + s.reason : 'Maintenance'); });
                day.reserved.forEach(function (s) { addBlock(body, day, 'sw-cal-booked', s, axis, px, 'Booked'); });
                var note = dayNote(day, data.resourceStatus);
                if (note) { body.appendChild(make('span', 'sw-cal-daynote', note)); }

                day.available.forEach(function (seg) {
                    var run = null;
                    var runs = [];
                    slotsFor(day, seg, state.policy, nowMs).forEach(function (slot) {
                        if (!slot.bookable) {
                            if (!run || run.reason !== slot.reason) { run = { reason: slot.reason, first: slot, last: slot }; runs.push(run); }
                            run.last = slot;
                            return;
                        }
                        run = null;
                        anyOffer = true;
                        var b = slotButton(day, i, seg, slot, axis, px);
                        if (!roving) { roving = b; }
                        if (state.sel && state.sel.day === i && state.sel.elapsed === slot.elapsed) { pressed = b; }
                        body.appendChild(b);
                    });
                    drawRuns(body, runs, axis, px);
                });
                if (state.sel && state.sel.day === i) { selectionBlocks(day, axis, px).forEach(function (b) { body.appendChild(b); }); }
                column.appendChild(srSummary(day, data.resourceStatus));
                el.grid.appendChild(column);
            });
            if (pressed) { roving = pressed; }
            if (roving) { roving.tabIndex = 0; }

            var status = data.resourceStatus;
            if (status === 'UNDER_MAINTENANCE') { showBanner('warn', 'This resource is under maintenance. Opening hours are shown, but nothing can be booked until maintenance ends.'); }
            else if (status === 'INACTIVE') { showBanner('warn', 'This resource is inactive and cannot be booked.'); }
            else if (!anyOffer) { showBanner('info', 'Nothing can be booked this week.', 'Next week →', function () { go(addDays(state.from, 7)); }); }
            else { showBanner(null); }
            renderPanel();
        }

        function countOffers(day, nowMs) {
            var n = 0;
            day.available.forEach(function (seg) {
                slotsFor(day, seg, state.policy, nowMs).forEach(function (s) { if (s.bookable) { n++; } });
            });
            return n;
        }

        function announceWeek() {
            var data = state.data, nowMs = Date.parse(data.serverNow), n = 0;
            data.days.forEach(function (d) { n += countOffers(d, nowMs); });
            announce('Showing ' + rangeLabel(data.days[0].date, data.days[6].date) + ' in ' + data.timeZone + ': ' + n + ' bookable times.');
        }

        function dayNote(day, status) {
            if (day.closed) { return 'Closed'; }
            if (day.available.length) { return ''; }
            if (status !== 'ACTIVE') { return 'Unavailable'; }
            if (day.maintenance.length && !day.reserved.length) { return 'Maintenance'; }
            if (day.reserved.length && !day.maintenance.length) { return 'Fully booked'; }
            return 'No free time';
        }

        /** Unbookable start times (past, too soon, beyond the window) are drawn as one muted band per run, not as buttons. */
        function drawRuns(body, runs, axis, px) {
            var step = gridStep(state.policy.slotMinutes);
            runs.forEach(function (r) {
                var lane = r.first.lane !== null && r.first.lane === r.last.lane ? r.first.lane : null;
                var b = positioned('sw-cal-off', { w0: r.first.wall, w1: r.last.wall + step, lane: lane }, axis, px);
                b.appendChild(make('span', 'sw-cal-label', r.reason === 'past' ? 'Past' : r.reason === 'soon' ? 'Too soon' : 'Not open yet'));
                b.title = 'Not bookable: ' + REASONS[r.reason];
                body.appendChild(b);
            });
        }

        function renderToolbar(data) {
            var offsets = {};
            data.days.forEach(function (d) { offsets[d.startOffset] = true; offsets[d.endOffset] = true; });
            var list = Object.keys(offsets).sort();
            setText(el.zone, data.timeZone + ' · UTC' + list.join(' / UTC'));
            var notes = [];
            data.days.forEach(function (d) {
                var c = d.dstChange;
                if (!c) { return; }
                var atWall = d.startWallMinute + c.atOffset;
                if (c.type === 'GAP') {
                    notes.push('Clocks go forward on ' + longDate(d.date, d.dayOfWeek) + ': that day has ' + (d.lengthMinutes / 60) + ' hours and '
                        + clock(atWall) + '–' + clock(atWall + c.shiftMinutes) + ' does not exist.');
                } else {
                    notes.push('Clocks go back on ' + longDate(d.date, d.dayOfWeek) + ': that day has ' + (d.lengthMinutes / 60) + ' hours and '
                        + clock(atWall - c.shiftMinutes) + '–' + clock(atWall) + ' happens twice, first at UTC' + d.startOffset
                        + ' (left), then at UTC' + d.endOffset + ' (right). Each can be booked separately.');
                }
            });
            el.dst.hidden = notes.length === 0;
            el.dst.textContent = notes.join(' ');
        }

        function renderAxis(axis, px) {
            var col = make('div', 'sw-cal-axis');
            col.appendChild(make('div', 'sw-cal-head sw-cal-head-spacer'));
            var body = make('div', 'sw-cal-axis-body');
            body.setAttribute('aria-hidden', 'true');
            for (var m = axis.start; m < axis.end; m += 60) {
                var label = make('span', 'sw-cal-hour', clock(m));
                label.style.top = ((m - axis.start) * px) + 'px';
                body.appendChild(label);
            }
            col.appendChild(body);
            return col;
        }

        function renderHead(day, data) {
            var head = make('div', 'sw-cal-head');
            var today = data.serverNow && day.startsAt <= data.serverNow && data.serverNow < day.endsAt;
            if (today) { head.classList.add('is-today'); }
            head.appendChild(make('span', 'dow', DOW[day.dayOfWeek].slice(0, 3)));
            head.appendChild(make('span', 'num', String(parseDate(day.date).d)));
            var tags = make('span', 'tags');
            if (today) { tags.appendChild(make('span', 'sw-cal-tag', 'Today')); }
            if (day.lengthMinutes !== 1440) {
                var t = make('span', 'sw-cal-tag is-dst', (day.lengthMinutes / 60) + ' h day');
                t.title = 'Daylight-saving change: this day has ' + (day.lengthMinutes / 60) + ' hours';
                tags.appendChild(t);
            }
            head.appendChild(tags);
            return head;
        }

        function positioned(cls, piece, axis, px) {
            var b = make('div', cls + (piece.lane !== null && piece.lane !== undefined ? ' sw-cal-lane sw-cal-lane-' + piece.lane : ''));
            var top = Math.max(0, piece.w0 - axis.start);
            var end = Math.min(axis.end, Math.max(piece.w1, piece.w0 + 1));
            b.style.top = (top * px) + 'px';
            b.style.height = Math.max((end - piece.w0) * px, 4) + 'px';
            b.setAttribute('aria-hidden', 'true');
            return b;
        }

        /** Draws a segment as one or two pieces (two in a repeated hour). Only the first piece carries the label. */
        function addBlock(body, day, cls, seg, axis, px, label) {
            pieces(day, seg.startOffset, seg.endOffset).forEach(function (piece, i) {
                var b = positioned(cls, piece, axis, px);
                if (label && i === 0) {
                    b.appendChild(make('span', 'sw-cal-label', label));
                    b.title = label + ', ' + stamp(day, seg.startOffset) + ' to ' + stamp(day, seg.endOffset);
                }
                body.appendChild(b);
            });
        }

        function renderTransition(body, day, axis, px) {
            var c = day.dstChange;
            if (!c) { return; }
            var from = day.startWallMinute + c.atOffset - (c.type === 'GAP' ? 0 : c.shiftMinutes);
            var b = positioned('sw-cal-shift is-' + c.type.toLowerCase(), { w0: from, w1: from + c.shiftMinutes, lane: null }, axis, px);
            if (c.type === 'GAP') {
                b.appendChild(make('span', 'sw-cal-label', 'Clocks forward'));
                b.title = 'No ' + clock(from) + '–' + clock(from + c.shiftMinutes) + ' today (clocks forward)';
            } else {
                b.title = clock(from) + '–' + clock(from + c.shiftMinutes) + ' happens twice (clocks back): UTC' + day.startOffset + ' on the left, UTC' + day.endOffset + ' on the right';
            }
            body.appendChild(b);
        }

        function slotButton(day, dayIndex, seg, slot, axis, px) {
            var b = make('button', 'sw-cal-slot' + (slot.lane !== null ? ' sw-cal-lane sw-cal-lane-' + slot.lane : ''));
            b.type = 'button';
            var step = gridStep(state.policy.slotMinutes);
            var segEndWall = wallEnd(day, seg.endOffset);
            var end = slot.lane === null ? Math.min(slot.wall + step, segEndWall) : slot.wall + step;
            b.style.top = ((slot.wall - axis.start) * px + 1) + 'px';
            b.style.height = Math.max((end - slot.wall) * px - 2, 6) + 'px';
            b.tabIndex = -1;
            b.setAttribute('data-day', String(dayIndex));
            b.setAttribute('data-wall', String(slot.wall));
            b.setAttribute('data-elapsed', String(slot.elapsed));
            if (slot.lane !== null) { b.setAttribute('data-lane', String(slot.lane)); }
            b.appendChild(make('span', 'sw-cal-slot-time', clock(slot.wall)));
            if (day.dstChange) {
                var off = make('span', 'sw-cal-slot-off', slot.offset); // compact; the full "UTC+02:00" is in the label and title
                off.setAttribute('aria-hidden', 'true');
                b.appendChild(off);
            }
            var what = longDate(day.date, day.dayOfWeek) + ', ' + clock(slot.wall) + (day.dstChange ? ' UTC' + slot.offset : '');
            if (slot.lane !== null) { b.setAttribute('aria-label', what + ', ' + (slot.lane === 0 ? 'first' : 'second') + ' time this hour happens, available'); }
            else { b.setAttribute('aria-label', what + ', available'); }
            b.title = what;
            var picked = !!state.sel && state.sel.day === dayIndex && state.sel.elapsed === slot.elapsed;
            b.setAttribute('aria-pressed', picked ? 'true' : 'false');
            b.addEventListener('click', function () { select(dayIndex, seg, slot); });
            return b;
        }

        function selectionBlocks(day, axis, px) {
            var sel = state.sel;
            return pieces(day, sel.elapsed, sel.elapsed + sel.duration).map(function (piece, i) {
                var b = positioned('sw-cal-sel', piece, axis, px);
                if (i === 0) {
                    b.appendChild(make('span', 'sw-cal-label', 'Your selection'));
                    b.appendChild(make('span', 'sw-cal-label-time', stamp(day, sel.elapsed) + ' – ' + stamp(day, sel.elapsed + sel.duration)));
                }
                return b;
            });
        }

        /** Every interval as text, for people who cannot see the grid. */
        function srSummary(day, status) {
            var ul = make('ul', 'visually-hidden');
            function line(prefix, s) { ul.appendChild(make('li', '', prefix + ' ' + stamp(day, s.startOffset) + ' to ' + stamp(day, s.endOffset))); }
            if (day.closed) { ul.appendChild(make('li', '', 'Closed all day')); }
            day.operating.forEach(function (s) { line('Open', s); });
            day.reserved.forEach(function (s) { line('Booked', s); });
            day.maintenance.forEach(function (s) { line(s.reason ? 'Maintenance (' + s.reason + ')' : 'Maintenance', s); });
            if (!day.closed && !day.available.length) { ul.appendChild(make('li', '', status !== 'ACTIVE' ? 'Not available: resource is not open for booking' : 'No free time')); }
            if (day.dstChange) {
                var c = day.dstChange;
                ul.appendChild(make('li', '', c.type === 'GAP' ? 'Clocks go forward: some local times do not exist'
                    : 'Clocks go back: the repeated hour is listed twice, first at UTC' + day.startOffset + ' then at UTC' + day.endOffset));
            }
            return ul;
        }

        function showBanner(kind, text, actionLabel, action) {
            el.banner.hidden = !kind;
            el.banner.className = 'sw-cal-banner' + (kind ? ' is-' + kind : '');
            el.banner.textContent = '';
            if (!kind) { return; }
            el.banner.appendChild(make('span', '', text));
            if (action) {
                var b = make('button', 'btn btn-sm btn-outline-secondary ms-2', actionLabel);
                b.type = 'button';
                b.addEventListener('click', action);
                el.banner.appendChild(b);
            }
        }

        // ---- selection and the review panel -------------------------------------------------------------------

        function segmentAt(day, elapsed) {
            for (var i = 0; i < day.available.length; i++) {
                var s = day.available[i];
                if (elapsed >= s.startOffset && elapsed < s.endOffset) { return s; }
            }
            return null;
        }

        function select(dayIndex, seg, slot) {
            var day = state.data.days[dayIndex];
            var policy = state.policy;
            var max = maxDuration(seg, slot.elapsed, policy);
            if (max < policy.minDurationMinutes) { return; }
            var keep = state.sel && state.sel.duration >= policy.minDurationMinutes && state.sel.duration <= max ? state.sel.duration : policy.minDurationMinutes;
            state.sel = { day: dayIndex, wall: slot.wall, elapsed: slot.elapsed, ms: slot.ms, duration: keep, key: makeKey() };
            state.focus = dayIndex;
            message('');
            render();
            var again = el.grid.querySelector('.sw-cal-slot[aria-pressed="true"]');
            if (again) { again.focus(); }
            announce('Selected ' + longDate(day.date, day.dayOfWeek) + ' at ' + stamp(day, slot.elapsed) + ', ' + duration(keep)
                + '. Ends ' + stamp(day, slot.elapsed + keep) + '. Use the booking panel to change the duration or confirm.');
            if (narrow.matches && el.panel.scrollIntoView) { el.panel.scrollIntoView({ behavior: 'smooth', block: 'nearest' }); }
        }

        function clearSelection(quiet) {
            state.sel = null;
            if (!quiet && state.data) { render(); } else { renderPanel(); }
        }

        function renderPanel() {
            var sel = state.sel, p = state.policy;
            setText(el.policy, p ? duration(p.minDurationMinutes) + ' to ' + duration(p.maxDurationMinutes) + ', in steps of '
                + duration(p.slotMinutes) + '. Start at least ' + (duration(p.minNoticeMinutes || 0) || '0 min')
                + ' from now and up to ' + p.maxAdvanceDays + ' days ahead.' : '');
            el.summary.hidden = !sel;
            el.hint.hidden = !!sel;
            if (!sel || !state.data) { return; }
            var day = state.data.days[sel.day];
            var seg = segmentAt(day, sel.elapsed);
            var max = seg ? maxDuration(seg, sel.elapsed, p) : p.minDurationMinutes;
            el.duration.textContent = '';
            durationOptions(p.minDurationMinutes, max, p.slotMinutes).forEach(function (d) {
                var o = make('option', '', duration(d));
                o.value = String(d);
                if (d === sel.duration) { o.selected = true; }
                el.duration.appendChild(o);
            });
            var endE = sel.elapsed + sel.duration;
            var lane = occurrence(day, sel.elapsed);
            setText(el.sumDate, longDate(day.date, day.dayOfWeek));
            setText(el.sumStart, stamp(day, sel.elapsed) + (lane === null ? '' : lane === 0 ? ' (first time this hour happens)' : ' (second time this hour happens)'));
            setText(el.sumEnd, stamp(day, endE) + (elapsedToWall(day, endE) >= 1440 ? ' (next day)' : ''));
            setText(el.sumZone, day.dstChange ? state.data.timeZone + ' (UTC' + day.startOffset + ' / UTC' + day.endOffset + ')' : state.data.timeZone + ' (UTC' + day.startOffset + ')');
            setText(el.sumResource, cfg.resourceName);
            el.confirm.setAttribute('aria-label', (cfg.simulated ? 'Submit simulated request for ' : 'Confirm booking of ') + cfg.resourceName + ' on ' + longDate(day.date, day.dayOfWeek) + ' from '
                + stamp(day, sel.elapsed) + ' to ' + stamp(day, endE));
        }

        function message(text, kind) {
            el.message.hidden = !text;
            el.message.className = 'alert alert-' + (kind || 'danger') + ' small my-3';
            el.message.textContent = text || '';
        }

        // ---- booking ----------------------------------------------------------------------------------------

        function submit() {
            var sel = state.sel;
            if (!sel || state.submitting) { return Promise.resolve(); }
            // exact instants: the day's start Instant plus elapsed minutes; no local date-time string is ever parsed
            var startMs = Date.parse(state.data.days[sel.day].startsAt) + sel.elapsed * 60000;
            var endMs = startMs + sel.duration * 60000;
            var headers = { 'Content-Type': 'application/json', Accept: 'application/json', 'Idempotency-Key': sel.key };
            if (cfg.csrf) { headers[cfg.csrfHeader] = cfg.csrf; }
            state.submitting = true;
            el.confirm.classList.add('is-loading');
            el.confirm.disabled = true;
            message('');
            return track(doFetch(cfg.bookUrl, {
                method: 'POST', credentials: 'same-origin', headers: headers,
                body: JSON.stringify({ resourceId: cfg.resourceId, start: isoInstant(startMs), end: isoInstant(endMs) })
            }).then(function (r) {
                return r.json().catch(function () { return null; }).then(function (body) { return { status: r.status, body: body }; });
            }).then(function (res) {
                if ((res.status === 201 || res.status === 200) && res.body && res.body.id) {
                    if (cfg.simulated) { announce('Simulated request recorded. Nothing was sent to the hostel office. Opening it now.'); }
                    navigate(cfg.confirmUrl + res.body.id + '?booked=1');
                    return;
                }
                finish();
                if (res.status === 409) {
                    message('That time is no longer available. The calendar has been refreshed: please choose another time.', 'warning');
                    state.sel = null;
                    load();
                } else if (res.status === 422 || res.status === 400) {
                    message((res.body && res.body.detail) || 'This ' + noun() + ' breaks a booking rule.', 'danger');
                    state.sel = null;
                    load();
                } else if (res.status === 401 || res.status === 403) {
                    message('Your session has ended or you no longer have access. Please sign in again.', 'danger');
                } else if (res.status === 404) {
                    message('This resource is no longer available.', 'danger');
                } else {
                    message('The ' + noun() + ' could not be completed. Please try again; repeating it is safe.', 'danger');
                }
                el.message.focus();
            }).catch(function () {
                finish();
                message('We could not reach the server. Check your connection and press ' + (cfg.simulated ? 'Submit' : 'Confirm') + ' again; repeating it is safe.', 'danger');
                el.message.focus();
            }));
        }

        function finish() {
            state.submitting = false;
            el.confirm.classList.remove('is-loading');
            el.confirm.disabled = false;
        }

        // ---- keyboard: a roving tabindex, arrow keys move between start times ---------------------------------------
        // Up/Down (and Home/End): previous/next time in chronological order within the day. Left/Right: the previous/next
        // day at the nearest time, or, inside a repeated hour, the other pass of the same wall time.

        function slotButtons() { return Array.prototype.slice.call(el.grid.querySelectorAll('.sw-cal-slot')); }

        function moveFocus(from, target) {
            if (!target) { return; }
            var d = +target.getAttribute('data-day');
            from.tabIndex = -1;
            target.tabIndex = 0;
            if (d !== state.focus) { state.focus = d; applyFocus(); } // reveal the day first (phones show one day)
            target.focus();
        }

        el.grid.addEventListener('keydown', function (event) {
            var current = document.activeElement;
            if (event.key === 'Escape' && state.sel) { event.preventDefault(); clearSelection(false); announce('Selection cleared.'); return; }
            if (!current || !current.classList || !current.classList.contains('sw-cal-slot')) { return; }
            var all = slotButtons();
            var index = all.indexOf(current);
            var day = +current.getAttribute('data-day'), wall = +current.getAttribute('data-wall');
            var lane = current.getAttribute('data-lane');
            var target = null;
            function sameDay(b) { return b && +b.getAttribute('data-day') === day ? b : null; }
            if (event.key === 'ArrowDown') { target = sameDay(all[index + 1]); }
            else if (event.key === 'ArrowUp') { target = sameDay(all[index - 1]); }
            else if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
                var step = event.key === 'ArrowLeft' ? -1 : 1;
                if (lane !== null) {
                    var other = String(+lane + step);
                    target = all.filter(function (b) {
                        return +b.getAttribute('data-day') === day && b.getAttribute('data-wall') === String(wall) && b.getAttribute('data-lane') === other;
                    })[0] || null;
                }
                for (var d = day + step; d >= 0 && d < 7 && !target; d += step) {
                    var best = null, gap = Infinity;
                    all.forEach(function (b) {
                        if (+b.getAttribute('data-day') === d) {
                            var diff = Math.abs(+b.getAttribute('data-wall') - wall);
                            if (diff < gap) { gap = diff; best = b; }
                        }
                    });
                    target = best;
                }
            } else if (event.key === 'Home') { target = all[0]; }
            else if (event.key === 'End') { target = all[all.length - 1]; }
            if (target) { event.preventDefault(); moveFocus(current, target); }
        });

        function applyFocus() {
            Array.prototype.forEach.call(el.grid.querySelectorAll('.sw-cal-day'), function (c, i) { c.classList.toggle('is-focus', i === state.focus); });
            Array.prototype.forEach.call(el.tabs.children, function (t, i) {
                t.classList.toggle('is-active', i === state.focus);
                t.setAttribute('aria-pressed', i === state.focus ? 'true' : 'false');
            });
        }

        // ---- wiring -----------------------------------------------------------------------------------------

        root.addEventListener('click', function (event) {
            var button = event.target.closest('[data-cal-action]');
            if (!button) { return; }
            var action = button.getAttribute('data-cal-action');
            if (action === 'prev') { go(addDays(state.from, -7)); }
            else if (action === 'next') { go(addDays(state.from, 7)); }
            else if (action === 'today') { go(todayLocal()); }
            else if (action === 'clear') { clearSelection(false); announce('Selection cleared.'); }
            else if (action === 'confirm') { submit(); }
        });

        el.jump.addEventListener('submit', function (event) {
            event.preventDefault();
            go(el.date.value);
        });

        el.duration.addEventListener('change', function () {
            if (!state.sel) { return; }
            state.sel.duration = +el.duration.value;
            state.sel.key = makeKey(); // a different request needs a different idempotency key
            render();
            var day = state.data.days[state.sel.day];
            announce('Duration ' + duration(state.sel.duration) + '. Ends ' + stamp(day, state.sel.elapsed + state.sel.duration) + '.');
        });

        if (narrow.addEventListener) {
            narrow.addEventListener('change', function () { if (state.data) { render(); } });
        }

        /** "Today" is whatever the server says it is in the resource's zone, never the browser's date. */
        function todayLocal() {
            if (state.data) {
                for (var i = 0; i < state.data.days.length; i++) {
                    var d = state.data.days[i];
                    if (d.startsAt <= state.data.serverNow && state.data.serverNow < d.endsAt) { return d.date; }
                }
            }
            return state.from;
        }

        el.date.min = MIN_DATE;
        el.date.max = MAX_DATE;
        var initial = root.dataset.initialDate;
        if (inRange(initial)) {
            go(initial);
        } else {
            // No date asked for: let the server say what "today" is in the resource's zone (one cheap one-day call).
            var discover = function () {
                showState('loading', 'Loading availability…');
                track(getJson(cfg.calendarUrl + '?days=1').then(function (first) { return go(first.from); }, function (err) {
                    showState('error', problem(err.status, err.body), 'Try again', discover);
                }));
            };
            discover();
        }

        return {
            state: state,
            go: go,
            /** Resolves when no load or booking request is in flight (for tests). */
            idle: function () {
                var p;
                var next = function () { p = state.pending; return Promise.resolve(p).then(function () { return p !== state.pending ? next() : undefined; }); };
                return next();
            }
        };
    }

    window.SlotWiseCalendar = {
        mount: mount,
        parseDate: parseDate, addDays: addDays, weekStart: weekStart, inRange: inRange, clock: clock, duration: duration,
        elapsedToWall: elapsedToWall, wallEnd: wallEnd, wallToElapsed: wallToElapsed, offsetAt: offsetAt, occurrence: occurrence,
        stamp: stamp, pieces: pieces, gridStep: gridStep, maxDuration: maxDuration, durationOptions: durationOptions,
        slotsFor: slotsFor, isoInstant: isoInstant, rangeLabel: rangeLabel
    };

    var root = document.getElementById('sw-cal');
    if (root) { window.SlotWiseCalendarInstance = mount(root); }
})();
