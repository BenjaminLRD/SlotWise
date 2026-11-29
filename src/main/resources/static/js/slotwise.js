/*
 * SlotWise: the only page script. Progressive enhancement, nothing works differently without it.
 *  - Submit buttons show a spinner and ignore a second click while a form is being sent.
 *  - The page is restored cleanly when the browser's back button brings it out of the cache.
 */
(function () {
    'use strict';
    document.addEventListener('submit', function (event) {
        var form = event.target;
        if (!(form instanceof HTMLFormElement) || event.defaultPrevented || form.method.toLowerCase() === 'get') {
            return;
        }
        var button = form.querySelector('button[type="submit"]:not([name])');
        if (!button) { return; }
        window.setTimeout(function () { // after the browser has collected the form data
            button.classList.add('is-loading');
            button.setAttribute('aria-busy', 'true');
        }, 0);
    });
    // "Go back" links: a real href as the no-JavaScript fallback, history.back() when scripts run
    // (a javascript: URL would be blocked by the Content-Security-Policy).
    document.addEventListener('click', function (event) {
        var link = event.target.closest ? event.target.closest('[data-history-back]') : null;
        if (link && window.history.length > 1) {
            event.preventDefault();
            window.history.back();
        }
    });
    window.addEventListener('pageshow', function (event) {
        if (event.persisted) {
            document.querySelectorAll('.is-loading').forEach(function (b) {
                b.classList.remove('is-loading');
                b.removeAttribute('aria-busy');
            });
        }
    });
})();
