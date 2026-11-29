/* Interactive campus map: selecting a marker (or a place in the list) shows that place's bookable spaces in the side panel.
   No framework, no inline handlers (the page's CSP only allows scripts from this origin). Works with mouse, touch and
   keyboard: the markers are real buttons, Enter/Space selects, Escape closes the panel. */
(function () {
    'use strict';
    var root = document.querySelector('[data-campus-map]');
    if (!root) { return; }

    var markers = Array.prototype.slice.call(root.querySelectorAll('[data-hotspot]'));
    var picks = Array.prototype.slice.call(root.querySelectorAll('[data-hotspot-pick]'));
    var places = Array.prototype.slice.call(root.querySelectorAll('.sw-map-place'));
    var empty = root.querySelector('[data-map-empty]');
    var current = null;

    function markerOf(id) {
        return markers.filter(function (m) { return m.getAttribute('data-hotspot') === id; })[0];
    }

    function show(id, focusPanel) {
        current = id;
        places.forEach(function (p) { p.hidden = p.id !== 'panel-' + id; });
        markers.forEach(function (m) {
            var on = m.getAttribute('data-hotspot') === id;
            m.classList.toggle('is-active', on);
            m.setAttribute('aria-expanded', on ? 'true' : 'false');
        });
        if (empty) { empty.hidden = id !== null; }
        if (id !== null && focusPanel) {
            var panel = document.getElementById('panel-' + id);
            if (panel) {
                var heading = panel.querySelector('h2');
                if (heading) { heading.setAttribute('tabindex', '-1'); heading.focus({ preventScroll: true }); }
                if (panel.scrollIntoView) { panel.scrollIntoView({ block: 'nearest', behavior: 'smooth' }); }
            }
        }
    }

    function close() {
        var previous = markerOf(current);
        show(null, false);
        if (previous) { previous.focus(); }
    }

    markers.forEach(function (m) {
        m.addEventListener('click', function () {
            var id = m.getAttribute('data-hotspot');
            if (current === id) { show(null, false); } else { show(id, true); }
        });
    });
    picks.forEach(function (b) {
        b.addEventListener('click', function () { show(b.getAttribute('data-hotspot-pick'), true); });
    });
    Array.prototype.slice.call(root.querySelectorAll('[data-map-close]')).forEach(function (b) {
        b.addEventListener('click', close);
    });
    document.addEventListener('keydown', function (event) {
        if (event.key === 'Escape' && current !== null) { close(); }
    });
})();
