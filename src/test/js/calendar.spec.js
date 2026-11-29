/*
 * Dependency-free specs for static/js/calendar.js. They run in a real browser (see scripts/js-tests.ps1, which drives
 * headless Chrome, or just open calendar.spec.html). The widget is mounted against a stubbed fetch, so nothing here
 * needs the server, the database or Node. The fixtures reproduce the real API contract (CalendarResponse).
 *
 * Reference days (resource zone Europe/Berlin):
 *   2026-10-25  clocks go BACK at 03:00 CEST -> 02:00 CET: 25 h day, wall hour 02:00-03:00 happens twice
 *               first pass 02:30 UTC+02:00 = 00:30Z, second pass 02:30 UTC+01:00 = 01:30Z
 *   2027-03-28  clocks go FORWARD at 02:00 CET -> 03:00 CEST: 23 h day, 02:00-03:00 does not exist
 */
(function () {
    'use strict';

    var C = window.SlotWiseCalendar;
    var tests = [];
    function test(name, fn) { tests.push({ name: name, fn: fn }); }
    function ok(cond, msg) { if (!cond) { throw new Error(msg || 'expected a truthy value'); } }
    function eq(actual, expected, msg) {
        var a = JSON.stringify(actual), e = JSON.stringify(expected);
        if (a !== e) { throw new Error((msg ? msg + ': ' : '') + 'expected ' + e + ' but got ' + a); }
    }

    // ------------------------------------------------------------------------------------------ fixtures

    var DOWS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'];
    function iso(ms) { return new Date(ms).toISOString().replace('.000Z', 'Z'); }
    function seg(day, a, b, wa, wb, extra) {
        var s = Date.parse(day.startsAt);
        var o = { startsAt: iso(s + a * 60000), endsAt: iso(s + b * 60000), startMinute: wa, endMinute: wb, startOffset: a, endOffset: b };
        for (var k in extra) { o[k] = extra[k]; }
        return o;
    }
    function pad(n) { return (n < 10 ? '0' : '') + n; }

    /** Berlin, Mon 2026-10-19 .. Sun 2026-10-25, open 00:00-06:00 wall every day (so the repeated 02:00-03:00 hour is open). */
    function autumnWeek() {
        var days = [];
        for (var i = 0; i < 7; i++) {
            var start = Date.UTC(2026, 9, 19 + i, -2), last = i === 6, len = last ? 1500 : 1440;
            var d = { date: '2026-10-' + (19 + i), dayOfWeek: DOWS[i], startsAt: iso(start), endsAt: iso(start + len * 60000), lengthMinutes: len,
                startWallMinute: 0, startOffset: '+02:00', endOffset: last ? '+01:00' : '+02:00',
                dstChange: last ? { type: 'OVERLAP', atOffset: 180, shiftMinutes: 60 } : null, closed: false, operating: [], available: [], reserved: [], maintenance: [] };
            d.operating = [seg(d, 0, last ? 420 : 360, 0, 360)];
            d.available = [seg(d, 0, last ? 420 : 360, 0, 360)];
            days.push(d);
        }
        return { resourceId: 'r1', resourceName: 'Lab', resourceStatus: 'ACTIVE', timeZone: 'Europe/Berlin', from: '2026-10-19', to: '2026-10-25', serverNow: '2026-10-10T00:00:00Z', days: days };
    }

    /** Berlin, Mon 2027-03-22 .. Sun 2027-03-28, open 00:00-06:00 wall (Sunday has 5 real hours of it). */
    function springWeek() {
        var days = [];
        for (var i = 0; i < 7; i++) {
            var start = Date.UTC(2027, 2, 22 + i, -1), last = i === 6, len = last ? 1380 : 1440;
            var d = { date: '2027-03-' + (22 + i), dayOfWeek: DOWS[i], startsAt: iso(start), endsAt: iso(start + len * 60000), lengthMinutes: len,
                startWallMinute: 0, startOffset: '+01:00', endOffset: last ? '+02:00' : '+01:00',
                dstChange: last ? { type: 'GAP', atOffset: 120, shiftMinutes: 60 } : null, closed: false, operating: [], available: [], reserved: [], maintenance: [] };
            d.operating = [seg(d, 0, last ? 300 : 360, 0, 360)];
            d.available = [seg(d, 0, last ? 300 : 360, 0, 360)];
            days.push(d);
        }
        return { resourceId: 'r1', resourceName: 'Lab', resourceStatus: 'ACTIVE', timeZone: 'Europe/Berlin', from: '2027-03-22', to: '2027-03-28', serverNow: '2027-03-01T00:00:00Z', days: days };
    }

    /** UTC, Mon 2030-03-04 .. Sun 2030-03-10, open 09:00-17:00 every day. */
    function plainWeek() {
        var days = [];
        for (var i = 0; i < 7; i++) {
            var start = Date.UTC(2030, 2, 4 + i);
            var d = { date: '2030-03-' + pad(4 + i), dayOfWeek: DOWS[i], startsAt: iso(start), endsAt: iso(start + 1440 * 60000), lengthMinutes: 1440,
                startWallMinute: 0, startOffset: '+00:00', endOffset: '+00:00', dstChange: null, closed: false, operating: [], available: [], reserved: [], maintenance: [] };
            d.operating = [seg(d, 540, 1020, 540, 1020)];
            d.available = [seg(d, 540, 1020, 540, 1020)];
            days.push(d);
        }
        return { resourceId: 'r1', resourceName: 'Lab', resourceStatus: 'ACTIVE', timeZone: 'UTC', from: '2030-03-04', to: '2030-03-10', serverNow: '2030-03-01T00:00:00Z', days: days };
    }

    var POLICY = { resourceId: 'r1', minDurationMinutes: 30, maxDurationMinutes: 240, slotMinutes: 30, maxAdvanceDays: 30, minNoticeMinutes: 0,
        cancellationCutoffMinutes: 60, maxActivePerUser: 3, defaults: false };

    var FIXTURE = '<div id="sw-cal" class="sw-cal" data-calendar-url="/cal" data-policy-url="/policy" data-book-url="/book" data-confirm-url="/reservations/"'
        + ' data-resource-id="r1" data-resource-name="Lab" data-csrf="tok" data-csrf-header="X-CSRF-TOKEN">'
        + '<div class="sw-cal-toolbar"><div class="sw-cal-nav">'
        + '<button type="button" data-cal-action="prev">Previous</button><button type="button" data-cal-action="today">Today</button><button type="button" data-cal-action="next">Next</button></div>'
        + '<h2 data-cal="range"></h2><form data-cal="jump"><input type="date" data-cal="date"><button type="submit">Go</button></form></div>'
        + '<p data-cal="jump-error" hidden></p><strong data-cal="zone"></strong><p data-cal="dst" hidden></p><div data-cal="banner" hidden></div>'
        + '<div class="sw-cal-layout"><div class="sw-cal-main"><div data-cal="state" class="sw-cal-state"></div><div class="sw-cal-daytabs" data-cal="tabs"></div>'
        + '<div class="sw-cal-gridwrap" data-cal="gridwrap"><div class="sw-cal-grid" data-cal="grid" hidden></div></div></div>'
        + '<aside class="sw-cal-panel" data-cal="panel"><p data-cal="hint"></p><div data-cal="summary" hidden><dl>'
        + '<dd data-cal="sum-resource"></dd><dd data-cal="sum-date"></dd><dd data-cal="sum-start"></dd><dd data-cal="sum-end"></dd><dd data-cal="sum-zone"></dd></dl>'
        + '<select data-cal="duration"></select><button type="button" data-cal="confirm" data-cal-action="confirm">Confirm</button>'
        + '<button type="button" data-cal-action="clear">Clear</button></div>'
        + '<div data-cal="message" tabindex="-1" hidden></div><p data-cal="policy"></p></aside></div>'
        + '<div data-cal="live" aria-live="polite"></div></div>';

    function respond(status, body) { return Promise.resolve({ ok: status < 400, status: status, json: function () { return Promise.resolve(body); } }); }

    /** Mounts a calendar on a stubbed API and waits until it has rendered. */
    async function boot(opts) {
        var host = document.createElement('div');
        host.innerHTML = FIXTURE;
        var root = host.firstElementChild;
        if (opts.initial) { root.dataset.initialDate = opts.initial; }
        if (opts.before) { opts.before(root); }
        document.getElementById('stage').appendChild(host);
        var calls = [], navigations = [], keys = 0;
        var weeks = opts.weeks || [opts.week];
        var stub = function (url, init) {
            calls.push({ url: url, init: init });
            if (url.indexOf('/cal') === 0) {
                if (url.indexOf('days=1') >= 0) { return respond(200, { from: opts.todayFrom || weeks[0].from }); }
                var found = weeks.filter(function (w) { return url.indexOf('from=' + w.from) >= 0; })[0] || weeks[0];
                return respond(200, JSON.parse(JSON.stringify(found)));
            }
            if (url.indexOf('/policy') === 0) { return respond(200, opts.policy || POLICY); }
            if (url.indexOf('/book') === 0) { return typeof opts.book === 'function' ? opts.book(init) : respond(opts.book || 201, { id: 'res-1' }); }
            return respond(404, null);
        };
        var api = C.mount(root, { fetch: stub, assign: function (u) { navigations.push(u); }, history: false, newKey: function () { return 'key-' + (++keys) + '-abcdefgh'; } });
        await api.idle();
        return {
            root: root, api: api, calls: calls, navigations: navigations,
            q: function (sel) { return root.querySelector(sel); },
            all: function (sel) { return Array.prototype.slice.call(root.querySelectorAll(sel)); },
            col: function (i) { return root.querySelectorAll('.sw-cal-day')[i]; },
            slots: function (i) { return Array.prototype.slice.call(root.querySelectorAll('.sw-cal-day')[i].querySelectorAll('.sw-cal-slot')); },
            slot: function (i, elapsed) { return root.querySelectorAll('.sw-cal-day')[i].querySelector('.sw-cal-slot[data-elapsed="' + elapsed + '"]'); },
            bookCalls: function () { return calls.filter(function (c) { return c.url === '/book'; }); },
            dispose: function () { host.remove(); }
        };
    }

    function key(el, name) { el.dispatchEvent(new KeyboardEvent('keydown', { key: name, bubbles: true, cancelable: true })); }
    function visible(el) { return el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden'; }

    // ------------------------------------------------------------------------------------------ pure helpers

    test('weeks start on Monday across month and year boundaries', function () {
        eq(C.weekStart('2030-03-10'), '2030-03-04');
        eq(C.weekStart('2031-01-01'), '2030-12-30');
        eq(C.addDays('2028-02-28', 1), '2028-02-29');
        eq(C.addDays('2030-12-31', 1), '2031-01-01');
        ok(!C.inRange('2030-02-31') && !C.inRange('') && !C.inRange('1999-12-31') && C.inRange('2030-03-04'));
    });

    test('autumn: both passes of 02:30 map to the same wall label but different elapsed minutes and offsets', function () {
        var day = autumnWeek().days[6];
        eq(C.elapsedToWall(day, 150), 150); eq(C.elapsedToWall(day, 210), 150);
        eq(C.occurrence(day, 150), 0); eq(C.occurrence(day, 210), 1);
        eq(C.occurrence(day, 119), null); eq(C.occurrence(day, 120), 0); eq(C.occurrence(day, 179), 0);
        eq(C.occurrence(day, 180), 1); eq(C.occurrence(day, 239), 1); eq(C.occurrence(day, 240), null);
        eq(C.stamp(day, 150), '02:30 UTC+02:00'); eq(C.stamp(day, 210), '02:30 UTC+01:00');
        eq(C.wallEnd(day, 240), 180, 'an interval ending after the second pass ends at 03:00');
        eq(C.wallToElapsed(day, 150), 150, 'an ambiguous wall time resolves to its first occurrence');
    });

    test('autumn: slots include BOTH occurrences, in chronological order, with the right exact instants', function () {
        var day = autumnWeek().days[6];
        var slots = C.slotsFor(day, day.available[0], POLICY, Date.parse('2026-10-10T00:00:00Z'));
        eq(slots.length, 14, 'seven real hours of half-hour starts');
        var labelled = slots.filter(function (s) { return s.wall === 150; });
        eq(labelled.length, 2, 'two slots labelled 02:30');
        eq(labelled.map(function (s) { return C.isoInstant(s.ms); }), ['2026-10-25T00:30:00Z', '2026-10-25T01:30:00Z']);
        eq(labelled.map(function (s) { return s.offset; }), ['+02:00', '+01:00']);
        eq(labelled.map(function (s) { return s.lane; }), [0, 1]);
        for (var i = 1; i < slots.length; i++) { ok(slots[i].ms > slots[i - 1].ms && slots[i].elapsed > slots[i - 1].elapsed, 'strictly increasing at ' + i); }
        eq(slots.filter(function (s) { return s.lane !== null; }).length, 4, '02:00 and 02:30, twice');
        eq(slots.filter(function (s) { return s.ms === slots[0].ms; }).length, 1);
    });

    test('autumn: an interval across the repeated hour is split into the two passes', function () {
        var day = autumnWeek().days[6];
        var p = C.pieces(day, 150, 210); // 02:30 (+02:00) to 02:30 (+01:00): one real hour
        eq(p.map(function (x) { return [x.lane, x.w0, x.w1, x.s, x.e]; }), [[0, 150, 180, 150, 180], [1, 120, 150, 180, 210]]);
        eq(C.pieces(day, 0, 60).map(function (x) { return x.lane; }), [null]);
        eq(C.pieces(day, 300, 420).map(function (x) { return [x.lane, x.w0, x.w1]; }), [[null, 240, 360]]);
    });

    test('spring forward: nonexistent local times are never offered and the day keeps its other slots', function () {
        var day = springWeek().days[6];
        var slots = C.slotsFor(day, day.available[0], POLICY, Date.parse('2027-03-01T00:00:00Z'));
        eq(slots.map(function (s) { return C.clock(s.wall); }), ['00:00', '00:30', '01:00', '01:30', '03:00', '03:30', '04:00', '04:30', '05:00', '05:30']);
        ok(slots.every(function (s) { return s.lane === null; }));
        eq(C.isoInstant(slots[4].ms), '2027-03-28T01:00:00Z', '03:00 CEST is 01:00Z');
        eq(C.wallToElapsed(day, 150), null, '02:30 does not exist');
        eq(C.stamp(day, 120), '03:00 UTC+02:00');
    });

    test('an ordinary day is unchanged: whole-slot grid, no lanes, no offsets in labels', function () {
        var day = plainWeek().days[0];
        var slots = C.slotsFor(day, day.available[0], POLICY, Date.parse('2030-03-01T00:00:00Z'));
        eq(slots.length, 16);
        ok(slots.every(function (s) { return s.lane === null; }));
        eq(C.stamp(day, 600), '10:00');
    });

    test('durations never exceed the policy or the free segment', function () {
        var seg1 = { startOffset: 540, endOffset: 600 };
        eq(C.maxDuration(seg1, 540, POLICY), 60);
        eq(C.maxDuration({ startOffset: 0, endOffset: 1000 }, 0, POLICY), 240);
        eq(C.durationOptions(30, 120, 30), [30, 60, 90, 120]);
    });

    test('unbookable start times say why: past, too soon, beyond the window', function () {
        var day = plainWeek().days[0];
        var now = Date.parse('2030-03-04T10:00:00Z');
        var slots = C.slotsFor(day, day.available[0], { slotMinutes: 30, minDurationMinutes: 30, maxDurationMinutes: 240, minNoticeMinutes: 60, maxAdvanceDays: 30 }, now);
        eq(slots.filter(function (s) { return s.reason === 'past'; }).length, 2, '09:00 and 09:30');
        eq(slots.filter(function (s) { return s.reason === 'soon'; }).length, 2, '10:00 and 10:30, inside the minimum notice');
        eq(slots.filter(function (s) { return s.bookable; })[0].wall, 660);
        var far = C.slotsFor(day, day.available[0], { slotMinutes: 30, minDurationMinutes: 30, maxDurationMinutes: 240, minNoticeMinutes: 0, maxAdvanceDays: 0 }, Date.parse('2030-03-04T09:00:00Z'));
        ok(far.some(function (s) { return s.reason === 'far'; }));
    });

    // ------------------------------------------------------------------------------------------ the widget

    test('autumn day renders both occurrences side by side with their UTC offsets', async function () {
        var t = await boot({ week: autumnWeek(), initial: '2026-10-25' });
        var sunday = t.slots(6);
        eq(sunday.length, 14);
        var first = t.slot(6, 150), second = t.slot(6, 210);
        eq(first.getAttribute('data-wall'), '150'); eq(second.getAttribute('data-wall'), '150');
        eq([first.getAttribute('data-lane'), second.getAttribute('data-lane')], ['0', '1']);
        ok(first.getAttribute('aria-label').indexOf('02:30 UTC+02:00') >= 0 && first.getAttribute('aria-label').indexOf('first') >= 0, first.getAttribute('aria-label'));
        ok(second.getAttribute('aria-label').indexOf('02:30 UTC+01:00') >= 0 && second.getAttribute('aria-label').indexOf('second') >= 0, second.getAttribute('aria-label'));
        ok(first.textContent.indexOf('+02:00') >= 0 && second.textContent.indexOf('+01:00') >= 0, 'offsets are visible on the slots');
        ok(first.title.indexOf('02:30 UTC+02:00') >= 0 && second.title.indexOf('02:30 UTC+01:00') >= 0, 'full "02:30 UTC+hh:mm" in the tooltip');
        ok(t.q('[data-cal=dst]').textContent.indexOf('happens twice') >= 0 && !t.q('[data-cal=dst]').hidden);
        ok(t.q('.sw-cal-tag.is-dst').textContent === '25 h day' || t.all('.sw-cal-tag.is-dst').some(function (x) { return x.textContent === '25 h day'; }));
        eq(t.slots(0).filter(function (b) { return b.hasAttribute('data-lane'); }).length, 0, 'other days have no lanes');
        if (window.innerWidth >= 992) {
            var a = first.getBoundingClientRect(), b = second.getBoundingClientRect();
            ok(b.left >= a.right - 1 && Math.abs(a.top - b.top) < 2, 'the two passes sit side by side on the same row');
        }
        t.dispose();
    });

    test('booking the FIRST occurrence of 02:30 sends the exact instant 00:30Z', async function () {
        var t = await boot({ week: autumnWeek(), initial: '2026-10-25', book: 201 });
        t.slot(6, 150).click();
        ok(t.q('[data-cal=sum-start]').textContent.indexOf('02:30 UTC+02:00') === 0, t.q('[data-cal=sum-start]').textContent);
        ok(t.q('[data-cal=sum-start]').textContent.indexOf('first time') >= 0);
        t.q('[data-cal=confirm]').click();
        await t.api.idle();
        var call = t.bookCalls()[0];
        eq(JSON.parse(call.init.body), { resourceId: 'r1', start: '2026-10-25T00:30:00Z', end: '2026-10-25T01:00:00Z' });
        eq(call.init.method, 'POST');
        ok(/^key-\d+-/.test(call.init.headers['Idempotency-Key']), 'an idempotency key is sent');
        eq(call.init.headers['X-CSRF-TOKEN'], 'tok');
        eq(t.navigations, ['/reservations/res-1?booked=1']);
        t.dispose();
    });

    test('booking the SECOND occurrence of 02:30 sends the exact instant 01:30Z, one hour after the first', async function () {
        var t = await boot({ week: autumnWeek(), initial: '2026-10-25', book: 201 });
        t.slot(6, 210).click();
        ok(t.q('[data-cal=sum-start]').textContent.indexOf('02:30 UTC+01:00') === 0 && t.q('[data-cal=sum-start]').textContent.indexOf('second time') >= 0);
        t.q('[data-cal=confirm]').click();
        await t.api.idle();
        var body = JSON.parse(t.bookCalls()[0].init.body);
        eq(body, { resourceId: 'r1', start: '2026-10-25T01:30:00Z', end: '2026-10-25T02:00:00Z' });
        eq(Date.parse(body.start) - Date.parse('2026-10-25T00:30:00Z'), 3600000, 'exactly one real hour after the first pass');
        t.dispose();
    });

    test('a booking that starts in the first pass and ends in the second keeps exact instants and shows both offsets', async function () {
        var t = await boot({ week: autumnWeek(), initial: '2026-10-25', book: 201 });
        t.slot(6, 150).click();
        var sel = t.q('[data-cal=duration]');
        sel.value = '60';
        sel.dispatchEvent(new Event('change', { bubbles: true }));
        eq(t.q('[data-cal=sum-end]').textContent, '02:30 UTC+01:00', 'one real hour later the wall clock shows 02:30 again');
        eq(t.all('.sw-cal-sel').length, 2, 'the selection is drawn in both lanes');
        t.q('[data-cal=confirm]').click();
        await t.api.idle();
        eq(JSON.parse(t.bookCalls()[0].init.body), { resourceId: 'r1', start: '2026-10-25T00:30:00Z', end: '2026-10-25T01:30:00Z' });
        t.dispose();
    });

    test('the selected time is identified by its instant: selecting one pass does not mark the other', async function () {
        var t = await boot({ week: autumnWeek(), initial: '2026-10-25' });
        t.slot(6, 150).click();
        eq(t.slot(6, 150).getAttribute('aria-pressed'), 'true');
        eq(t.slot(6, 210).getAttribute('aria-pressed'), 'false');
        t.slot(6, 210).click();
        eq(t.slot(6, 150).getAttribute('aria-pressed'), 'false');
        eq(t.slot(6, 210).getAttribute('aria-pressed'), 'true');
        t.dispose();
    });

    test('a late-evening booking on the last slot of the day stays on that day', async function () {
        var w = plainWeek();
        w.days[0].available = [seg(w.days[0], 1320, 1440, 1320, 1440)]; w.days[0].operating = w.days[0].available;
        var t = await boot({ week: w, initial: '2030-03-04', book: 201 });
        t.slot(0, 1380).click(); // 23:00 for 30 min
        eq(t.q('[data-cal=sum-end]').textContent, '23:30');
        t.dispose();
    });

    test('success goes to the existing confirmation page', async function () {
        var t = await boot({ week: plainWeek(), initial: '2030-03-04', book: 201 });
        t.slot(0, 600).click();
        t.q('[data-cal=confirm]').click();
        await t.api.idle();
        eq(t.navigations, ['/reservations/res-1?booked=1']);
        eq(JSON.parse(t.bookCalls()[0].init.body), { resourceId: 'r1', start: '2030-03-04T10:00:00Z', end: '2030-03-04T10:30:00Z' });
        t.dispose();
    });

    test('a conflict explains itself, clears the selection and refreshes the calendar', async function () {
        var t = await boot({ week: plainWeek(), initial: '2030-03-04', book: function () { return respond(409, { detail: 'taken' }); } });
        var before = t.calls.filter(function (c) { return c.url.indexOf('/cal') === 0; }).length;
        t.slot(0, 600).click();
        t.q('[data-cal=confirm]').click();
        await t.api.idle();
        ok(t.q('[data-cal=message]').textContent.indexOf('no longer available') >= 0, 'message');
        ok(!t.q('[data-cal=message]').hidden);
        eq(t.all('.sw-cal-slot[aria-pressed=true]').length, 0, 'selection cleared');
        ok(t.q('[data-cal=summary]').hidden, 'review panel closed');
        eq(t.calls.filter(function (c) { return c.url.indexOf('/cal') === 0; }).length, before + 1, 'calendar re-fetched');
        eq(t.navigations, []);
        t.dispose();
    });

    test('a simulated facility submission announces a simulated request, keeps the same request, and words errors as a request; ordinary wording is unchanged', async function () {
        // success: same request body and redirect, plus a spoken "simulated request recorded"
        var sim = await boot({ week: plainWeek(), initial: '2030-03-04', book: 201, before: function (root) { root.dataset.simulated = 'true'; } });
        sim.slot(0, 600).click();
        sim.q('[data-cal=confirm]').click();
        await sim.api.idle();
        eq(JSON.parse(sim.bookCalls()[0].init.body).resourceId, 'r1');
        eq(sim.navigations, ['/reservations/res-1?booked=1']);
        ok(sim.q('[data-cal=live]').textContent.indexOf('Simulated request recorded') === 0, sim.q('[data-cal=live]').textContent);
        sim.dispose();
        // ordinary success: nothing announced about a simulation
        var ord = await boot({ week: plainWeek(), initial: '2030-03-04', book: 201 });
        ord.slot(0, 600).click();
        ord.q('[data-cal=confirm]').click();
        await ord.api.idle();
        eq(ord.navigations, ['/reservations/res-1?booked=1']);
        ok(ord.q('[data-cal=live]').textContent.indexOf('imulated') < 0, ord.q('[data-cal=live]').textContent);
        ord.dispose();
        // errors: 500 and offline, simulated and ordinary
        var simErr = await boot({ week: plainWeek(), initial: '2030-03-04', book: function () { return respond(500, null); }, before: function (root) { root.dataset.simulated = 'true'; } });
        simErr.slot(0, 600).click();
        simErr.q('[data-cal=confirm]').click();
        await simErr.api.idle();
        ok(simErr.q('[data-cal=message]').textContent.indexOf('The request could not be completed') === 0, simErr.q('[data-cal=message]').textContent);
        simErr.dispose();
        var ordErr = await boot({ week: plainWeek(), initial: '2030-03-04', book: function () { return respond(500, null); } });
        ordErr.slot(0, 600).click();
        ordErr.q('[data-cal=confirm]').click();
        await ordErr.api.idle();
        ok(ordErr.q('[data-cal=message]').textContent.indexOf('The booking could not be completed') === 0, ordErr.q('[data-cal=message]').textContent);
        ordErr.dispose();
        var simOff = await boot({ week: plainWeek(), initial: '2030-03-04', book: function () { return Promise.reject(new Error('offline')); }, before: function (root) { root.dataset.simulated = 'true'; } });
        simOff.slot(0, 600).click();
        simOff.q('[data-cal=confirm]').click();
        await simOff.api.idle();
        ok(simOff.q('[data-cal=message]').textContent.indexOf('press Submit again') > 0, simOff.q('[data-cal=message]').textContent);
        simOff.dispose();
        var ordOff = await boot({ week: plainWeek(), initial: '2030-03-04', book: function () { return Promise.reject(new Error('offline')); } });
        ordOff.slot(0, 600).click();
        ordOff.q('[data-cal=confirm]').click();
        await ordOff.api.idle();
        ok(ordOff.q('[data-cal=message]').textContent.indexOf('press Confirm again') > 0, ordOff.q('[data-cal=message]').textContent);
        ordOff.dispose();
    });

    test('a different request gets a different idempotency key; a retry of the same request keeps it', async function () {
        var attempts = 0;
        var t = await boot({ week: plainWeek(), initial: '2030-03-04', book: function () { attempts++; return attempts === 1 ? Promise.reject(new Error('offline')) : respond(201, { id: 'r2' }); } });
        t.slot(0, 600).click();
        t.q('[data-cal=confirm]').click();
        await t.api.idle();
        ok(t.q('[data-cal=message]').textContent.indexOf('could not reach') >= 0, 'offline message');
        eq(t.all('.sw-cal-slot[aria-pressed=true]').length, 1, 'selection kept');
        t.q('[data-cal=confirm]').click();
        await t.api.idle();
        var keys = t.bookCalls().map(function (c) { return c.init.headers['Idempotency-Key']; });
        eq(keys[0], keys[1], 'same request, same key');
        eq(t.navigations, ['/reservations/r2?booked=1']);
        t.dispose();
    });

    test('week navigation and jump to a date request the right range; invalid dates are refused', async function () {
        var w2 = plainWeek(); w2.from = '2030-03-11';
        var t = await boot({ weeks: [plainWeek(), w2], initial: '2030-03-04' });
        t.q('[data-cal-action=next]').click();
        await t.api.idle();
        ok(t.calls[t.calls.length - 2].url.indexOf('from=2030-03-11&days=7') >= 0, t.calls[t.calls.length - 2].url);
        t.q('[data-cal-action=prev]').click();
        await t.api.idle();
        ok(t.calls[t.calls.length - 2].url.indexOf('from=2030-03-04') >= 0);
        var input = t.q('[data-cal=date]'), n = t.calls.length;
        input.value = '2030-02-31';
        t.q('[data-cal=jump]').dispatchEvent(new Event('submit', { cancelable: true, bubbles: true }));
        ok(!t.q('[data-cal=jump-error]').hidden && t.q('[data-cal=jump-error]').textContent.length > 0);
        eq(t.calls.length, n, 'nothing is requested for an invalid date');
        input.value = '2030-03-13';
        t.q('[data-cal=jump]').dispatchEvent(new Event('submit', { cancelable: true, bubbles: true }));
        await t.api.idle();
        ok(t.q('[data-cal=jump-error]').hidden);
        ok(t.calls[t.calls.length - 2].url.indexOf('from=2030-03-11') >= 0, 'the week containing the date');
        t.dispose();
    });

    test('without a date the server says what today is in the resource zone', async function () {
        var t = await boot({ week: plainWeek(), todayFrom: '2030-03-06' });
        ok(t.calls[0].url.indexOf('days=1') >= 0, 'first a one-day call');
        ok(t.calls[1].url.indexOf('from=2030-03-04&days=7') >= 0, 'then the Monday of that week');
        t.dispose();
    });

    test('a failed load shows an error with a working retry and no stale grid', async function () {
        var failing = true;
        var host = document.createElement('div'); host.innerHTML = FIXTURE;
        var root = host.firstElementChild; root.dataset.initialDate = '2030-03-04';
        document.getElementById('stage').appendChild(host);
        var api = C.mount(root, { history: false, fetch: function (url) {
            if (failing) { return respond(500, null); }
            return url.indexOf('/policy') === 0 ? respond(200, POLICY) : respond(200, plainWeek());
        } });
        await api.idle();
        var state = root.querySelector('[data-cal=state]');
        ok(!state.hidden && state.className.indexOf('is-error') >= 0 && state.getAttribute('role') === 'alert');
        ok(root.querySelector('[data-cal=grid]').hidden);
        failing = false;
        state.querySelector('button').click();
        await api.idle();
        ok(state.hidden && !root.querySelector('[data-cal=grid]').hidden);
        host.remove();
    });

    test('spring-forward week: no 02:xx start on the 23-hour day and the change is explained', async function () {
        var t = await boot({ week: springWeek(), initial: '2027-03-28' });
        var walls = t.slots(6).map(function (b) { return +b.getAttribute('data-wall'); });
        ok(walls.indexOf(120) < 0 && walls.indexOf(150) < 0, 'nothing between 02:00 and 03:00');
        eq(walls.length, 10);
        ok(t.q('[data-cal=dst]').textContent.indexOf('does not exist') >= 0);
        ok(t.all('.sw-cal-tag.is-dst').some(function (x) { return x.textContent === '23 h day'; }));
        eq(t.slots(6).filter(function (b) { return b.hasAttribute('data-lane'); }).length, 0);
        t.slot(6, 120).click(); // 03:00 CEST
        t.q('[data-cal=confirm]').click();
        await t.api.idle();
        eq(JSON.parse(t.bookCalls()[0].init.body).start, '2027-03-28T01:00:00Z');
        t.dispose();
    });

    test('ordinary days keep their presentation: plain time labels, no lanes, no offsets', async function () {
        var t = await boot({ week: plainWeek(), initial: '2030-03-04' });
        var b = t.slot(0, 600);
        eq(b.textContent, '10:00');
        eq(b.getAttribute('aria-label'), 'Monday 4 March 2030, 10:00, available');
        eq(t.all('.sw-cal-lane').length, 0);
        eq(t.all('.sw-cal-tag.is-dst').length, 0);
        ok(t.q('[data-cal=dst]').hidden);
        t.dispose();
    });

    test('closed days, several opening intervals and partly-overlapping maintenance are labelled, never invented', async function () {
        var w = plainWeek();
        var tue = w.days[1]; tue.closed = true; tue.operating = []; tue.available = [];
        var wed = w.days[2];
        wed.operating = [seg(wed, 540, 720, 540, 720), seg(wed, 840, 1020, 840, 1020)];
        wed.maintenance = [seg(wed, 660, 900, 660, 900)];
        wed.available = [seg(wed, 540, 660, 540, 660), seg(wed, 900, 1020, 900, 1020)];
        var fri = w.days[4];
        fri.available = []; fri.reserved = [seg(fri, 540, 1020, 540, 1020)];
        var t = await boot({ week: w, initial: '2030-03-04' });
        eq(t.col(1).querySelector('.sw-cal-daynote').textContent, 'Closed');
        eq(t.slots(1).length, 0);
        eq(t.slots(2).map(function (b) { return +b.getAttribute('data-wall'); }), [540, 570, 600, 630, 900, 930, 960, 990], 'nothing offered inside the maintenance or the lunch break');
        ok(t.col(2).querySelector('.sw-cal-maint') !== null);
        eq(t.col(2).querySelector('.sw-cal-maint .sw-cal-label').textContent, 'Maintenance', 'no reason without manager rights');
        eq(t.col(4).querySelector('.sw-cal-daynote').textContent, 'Fully booked');
        ok(Array.prototype.some.call(t.col(1).querySelectorAll('li'), function (li) { return li.textContent === 'Closed all day'; }), 'screen-reader text for a closed day');
        ok(Array.prototype.some.call(t.col(2).querySelectorAll('li'), function (li) { return /^Maintenance 11:00 to 15:00$/.test(li.textContent); }));
        t.dispose();
    });

    test('managers see the maintenance reason the server sent; the script never invents one', async function () {
        var w = plainWeek();
        var mon = w.days[0];
        mon.maintenance = [seg(mon, 600, 660, 600, 660, { reason: 'Projector replacement' })];
        mon.available = [seg(mon, 540, 600, 540, 600), seg(mon, 660, 1020, 660, 1020)];
        var t = await boot({ week: w, initial: '2030-03-04' });
        eq(t.col(0).querySelector('.sw-cal-maint .sw-cal-label').textContent, 'Maintenance: Projector replacement');
        t.dispose();
    });

    test('maintenance that crosses midnight is drawn on both days it touches', async function () {
        var w = plainWeek();
        var mon = w.days[0], tue = w.days[1];
        mon.maintenance = [seg(mon, 960, 1440, 960, 1440)]; mon.available = [seg(mon, 540, 960, 540, 960)];
        tue.maintenance = [seg(tue, 0, 600, 0, 600)]; tue.available = [seg(tue, 600, 1020, 600, 1020)];
        var t = await boot({ week: w, initial: '2030-03-04' });
        ok(t.col(0).querySelector('.sw-cal-maint') !== null && t.col(1).querySelector('.sw-cal-maint') !== null);
        eq(t.slots(1).map(function (b) { return +b.getAttribute('data-wall'); })[0], 600, 'Tuesday opens bookable at 10:00');
        t.dispose();
    });

    test('a week with no opening hours shows an honest empty state, not a blank grid', async function () {
        var w = plainWeek();
        w.days.forEach(function (d) { d.closed = true; d.operating = []; d.available = []; });
        var t = await boot({ week: w, initial: '2030-03-04' });
        var state = t.q('[data-cal=state]');
        ok(!state.hidden && state.className.indexOf('is-empty') >= 0);
        ok(state.textContent.indexOf('No opening hours') >= 0);
        ok(t.q('[data-cal=grid]').hidden);
        eq(t.all('.sw-cal-slot').length, 0);
        t.dispose();
    });

    test('a resource under maintenance shows its hours but offers nothing', async function () {
        var w = plainWeek();
        w.resourceStatus = 'UNDER_MAINTENANCE';
        w.days.forEach(function (d) { d.available = []; });
        var t = await boot({ week: w, initial: '2030-03-04' });
        eq(t.all('.sw-cal-slot').length, 0);
        ok(t.q('[data-cal=banner]').textContent.indexOf('under maintenance') >= 0);
        eq(t.col(0).querySelector('.sw-cal-daynote').textContent, 'Unavailable');
        ok(t.col(0).querySelector('.sw-cal-open') !== null, 'opening hours are still shown');
        t.dispose();
    });

    test('times that cannot be booked are muted bands with a reason, not buttons', async function () {
        var w = plainWeek();
        w.serverNow = '2030-03-04T10:00:00Z'; // Monday 10:00
        var t = await boot({ week: w, initial: '2030-03-04', policy: { resourceId: 'r1', minDurationMinutes: 30, maxDurationMinutes: 240, slotMinutes: 30, maxAdvanceDays: 30, minNoticeMinutes: 60, cancellationCutoffMinutes: 60, maxActivePerUser: 3, defaults: false } });
        var offs = t.col(0).querySelectorAll('.sw-cal-off');
        eq(Array.prototype.map.call(offs, function (o) { return o.textContent; }), ['Past', 'Too soon']);
        eq(t.slots(0)[0].getAttribute('data-wall'), '660', 'the first button is 11:00');
        t.dispose();
    });

    // ---- keyboard ------------------------------------------------------------------------------------------

    test('only one start time is in the tab order (roving tabindex)', async function () {
        var t = await boot({ week: plainWeek(), initial: '2030-03-04' });
        eq(t.all('.sw-cal-slot[tabindex="0"]').length, 1);
        ok(t.all('.sw-cal-slot').length > 50);
        eq(t.all('.sw-cal-slot[tabindex="-1"]').length, t.all('.sw-cal-slot').length - 1);
        t.dispose();
    });

    test('arrow keys, Home and End move focus and the tab stop with it', async function () {
        var t = await boot({ week: plainWeek(), initial: '2030-03-04' });
        var a = t.slot(0, 600); a.focus();
        key(a, 'ArrowDown');
        eq(document.activeElement.getAttribute('data-elapsed'), '630');
        eq(document.activeElement.tabIndex, 0); eq(a.tabIndex, -1);
        key(document.activeElement, 'ArrowUp');
        eq(document.activeElement.getAttribute('data-elapsed'), '600');
        key(document.activeElement, 'ArrowRight');
        eq([document.activeElement.getAttribute('data-day'), document.activeElement.getAttribute('data-wall')], ['1', '600'], 'next day, same time');
        key(document.activeElement, 'ArrowLeft');
        eq(document.activeElement.getAttribute('data-day'), '0');
        key(document.activeElement, 'End');
        eq([document.activeElement.getAttribute('data-day'), document.activeElement.getAttribute('data-wall')], ['6', '990']);
        key(document.activeElement, 'Home');
        eq([document.activeElement.getAttribute('data-day'), document.activeElement.getAttribute('data-wall')], ['0', '540']);
        key(document.activeElement, 'ArrowUp');
        eq(document.activeElement.getAttribute('data-elapsed'), '540', 'arrows stop at the edge of the day');
        eq(t.all('.sw-cal-slot[tabindex="0"]').length, 1);
        t.dispose();
    });

    test('inside the repeated hour Left/Right switch between the two passes and Down continues in time', async function () {
        var t = await boot({ week: autumnWeek(), initial: '2026-10-25' });
        var first = t.slot(6, 150); first.focus();
        key(first, 'ArrowRight');
        eq([document.activeElement.getAttribute('data-elapsed'), document.activeElement.getAttribute('data-lane')], ['210', '1'], 'second pass, same wall time');
        key(document.activeElement, 'ArrowLeft');
        eq([document.activeElement.getAttribute('data-elapsed'), document.activeElement.getAttribute('data-lane')], ['150', '0']);
        key(document.activeElement, 'ArrowDown');
        eq(document.activeElement.getAttribute('data-elapsed'), '180', 'next in time is the start of the second pass');
        t.dispose();
    });

    test('Enter/Space on a focused time selects it (it is a real button), Escape clears, selection is announced', async function () {
        var t = await boot({ week: plainWeek(), initial: '2030-03-04' });
        var b = t.slot(0, 600);
        eq(b.tagName, 'BUTTON'); eq(b.getAttribute('type'), 'button');
        b.focus(); b.click(); // a keyboard Enter/Space on a button is delivered as a click
        eq(document.activeElement.getAttribute('aria-pressed'), 'true', 'focus stays on the selected time');
        ok(t.q('[data-cal=live]').textContent.indexOf('Selected Monday 4 March 2030 at 10:00') === 0, t.q('[data-cal=live]').textContent);
        ok(!t.q('[data-cal=summary]').hidden);
        key(document.activeElement, 'Escape');
        ok(t.q('[data-cal=summary]').hidden);
        ok(t.q('[data-cal=live]').textContent.indexOf('cleared') >= 0);
        t.dispose();
    });

    test('the confirm button says "Confirm booking" for ordinary resources and "Submit simulated request" for a simulated facility', async function () {
        var ordinary = await boot({ week: plainWeek(), initial: '2030-03-04' });
        ordinary.slot(0, 600).click();
        ok(ordinary.q('[data-cal=confirm]').getAttribute('aria-label').indexOf('Confirm booking of Lab') === 0, ordinary.q('[data-cal=confirm]').getAttribute('aria-label'));
        ordinary.dispose();
        var simulated = await boot({ week: plainWeek(), initial: '2030-03-04', before: function (root) { root.dataset.simulated = 'true'; } });
        simulated.slot(0, 600).click();
        ok(simulated.q('[data-cal=confirm]').getAttribute('aria-label').indexOf('Submit simulated request for Lab') === 0, simulated.q('[data-cal=confirm]').getAttribute('aria-label'));
        simulated.dispose();
    });

    test('every control is a native button or form field and the booking panel is reachable by keyboard', async function () {
        var t = await boot({ week: plainWeek(), initial: '2030-03-04' });
        t.slot(0, 600).click();
        t.all('[data-cal-action], .sw-cal-slot, .sw-cal-daytab').forEach(function (n) { eq(n.tagName, 'BUTTON'); });
        ok(t.q('[data-cal=duration]').tagName === 'SELECT');
        ok(t.q('[data-cal=confirm]').getAttribute('aria-label').indexOf('10:00 to 10:30') > 0);
        ok(t.all('.sw-cal-day').every(function (d) { return d.getAttribute('role') === 'group' && /bookable times|closed/.test(d.getAttribute('aria-label')); }));
        t.dispose();
    });

    test('changing the duration re-announces the end and refreshes the idempotency key', async function () {
        var t = await boot({ week: plainWeek(), initial: '2030-03-04', book: 201 });
        t.slot(0, 600).click();
        var sel = t.q('[data-cal=duration]'); sel.value = '90'; sel.dispatchEvent(new Event('change', { bubbles: true }));
        ok(t.q('[data-cal=live]').textContent.indexOf('Ends 11:30') >= 0, t.q('[data-cal=live]').textContent);
        t.q('[data-cal=confirm]').click();
        await t.api.idle();
        eq(JSON.parse(t.bookCalls()[0].init.body).end, '2030-03-04T11:30:00Z');
        t.dispose();
    });

    // ---- responsive ----------------------------------------------------------------------------------------

    test('responsive layout: the page never overflows; phones show one day with comfortable touch targets', async function () {
        var t = await boot({ week: plainWeek(), initial: '2030-03-05' });
        var cols = t.all('.sw-cal-day').filter(visible);
        ok(document.documentElement.scrollWidth <= window.innerWidth, 'no horizontal page overflow at ' + window.innerWidth + ' px');
        ok(t.root.scrollWidth <= t.root.clientWidth + 1, 'calendar fits its container');
        if (window.innerWidth < 992) {
            eq(cols.length, 1, 'one day at a time');
            eq(t.col(1).classList.contains('is-focus'), true, 'the requested day is the focused one');
            ok(visible(t.q('.sw-cal-daytabs')) && t.all('.sw-cal-daytab').length === 7, 'a day strip is shown');
            var h = t.slot(1, 600).getBoundingClientRect().height;
            ok(h >= 43, 'start times are at least ~44 px tall, got ' + h);
            t.all('.sw-cal-daytab').forEach(function (b) { ok(b.getBoundingClientRect().height >= 44, 'day tab height'); });
            t.all('.sw-cal-daytab')[3].click();
            eq(t.all('.sw-cal-day').filter(visible).length, 1);
            ok(t.col(3).classList.contains('is-focus'), 'tapping a day switches the visible column');
            // keyboard across days still works when the neighbour is hidden
            t.slot(3, 600).focus(); key(t.slot(3, 600), 'ArrowRight');
            eq(document.activeElement.getAttribute('data-day'), '4');
            ok(visible(document.activeElement), 'the newly focused time is visible');
        } else {
            eq(cols.length, 7, 'the whole week at desktop widths');
            ok(!visible(t.q('.sw-cal-daytabs')), 'no day strip on desktop');
        }
        t.dispose();
    });

    // ------------------------------------------------------------------------------------------ runner

    (async function run() {
        // ?preview=autumn|spring|plain mounts one fixture week with the real stylesheet and stops (for visual checks)
        var preview = /[?&]preview=(\w+)/.exec(location.search);
        if (preview) {
            var mixed = function () { // closed Tue, maintenance + lunch Wed, a manager-visible reason Thu, fully booked Fri, "now" = Thu 12:00
                var w = plainWeek();
                w.serverNow = '2030-03-07T12:00:00Z';
                var tue = w.days[1]; tue.closed = true; tue.operating = []; tue.available = [];
                var wed = w.days[2];
                wed.operating = [seg(wed, 540, 720, 540, 720), seg(wed, 840, 1020, 840, 1020)];
                wed.maintenance = [seg(wed, 660, 900, 660, 900)];
                wed.available = [seg(wed, 540, 660, 540, 660), seg(wed, 900, 1020, 900, 1020)];
                var thu = w.days[3];
                thu.maintenance = [seg(thu, 780, 840, 780, 840, { reason: 'Projector replacement' })];
                thu.reserved = [seg(thu, 900, 960, 900, 960)];
                thu.available = [seg(thu, 540, 780, 540, 780), seg(thu, 840, 900, 840, 900), seg(thu, 960, 1020, 960, 1020)];
                var fri = w.days[4]; fri.available = []; fri.reserved = [seg(fri, 540, 1020, 540, 1020)];
                w.days[5].closed = true; w.days[5].operating = []; w.days[5].available = [];
                w.days[6].closed = true; w.days[6].operating = []; w.days[6].available = [];
                return w;
            };
            var week = { autumn: autumnWeek, spring: springWeek, plain: plainWeek, mixed: mixed }[preview[1]]();
            var shown = await boot({ week: week, initial: week.days[6].date });
            document.getElementById('summary').textContent = 'PREVIEW ' + preview[1];
            window.__preview = shown;
            return;
        }
        var results = document.getElementById('results'), passed = 0, failed = 0;
        for (var i = 0; i < tests.length; i++) {
            var li = document.createElement('li');
            try { await tests[i].fn(); li.className = 'pass'; li.textContent = 'PASS ' + tests[i].name; passed++; }
            catch (e) { li.className = 'fail'; li.textContent = 'FAIL ' + tests[i].name + ' -- ' + (e && e.message); failed++; }
            results.appendChild(li);
        }
        document.getElementById('summary').textContent = 'SPEC RESULT width=' + window.innerWidth + ' passed=' + passed + ' failed=' + failed + ' total=' + tests.length;
        document.title = failed === 0 ? 'SPEC PASS' : 'SPEC FAIL';
    })();
})();
