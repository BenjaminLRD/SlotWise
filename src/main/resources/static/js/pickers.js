/* Date and time fields: a click anywhere inside the field (the shown value, the empty space, the icon) opens the browser's
   own picker, not only a click on the small calendar or clock icon. Native <input type="date|time"> fields only: no library,
   no replacement widget, so typing, Tab/arrow-key editing, min/max, step and validation are exactly the browser's.
   - Only a pointer click that began on the input itself reacts; a click on a label (the browser forwards a second click to the field) and surrounding text never open a picker.
   - A click on the icon zone is left to the browser (it already opens the picker; opening it twice would flicker).
   - Browsers without HTMLInputElement.showPicker() (older ones) keep the native icon behaviour; nothing breaks.
   - Disabled and read-only fields never open. Keyboard use is untouched (Alt+Down / F4 / Space as before). */
(function () {
    'use strict';

    var ICON_ZONE = 36; // px at the end of the field that belong to the browser's own icon

    function isPickerField(node) {
        return node && node.tagName === 'INPUT' && (node.type === 'date' || node.type === 'time');
    }

    function onIcon(input, event) {
        var rect = input.getBoundingClientRect();
        var rtl = window.getComputedStyle(input).direction === 'rtl';
        return rtl ? event.clientX < rect.left + ICON_ZONE : event.clientX > rect.right - ICON_ZONE;
    }

    // A click on a <label> makes the browser dispatch a second, forwarded click to its field; that one must not open the picker. Only a
    // click whose pointer press also began on the field itself counts, so remember where the press began.
    var pressedOn = null;
    document.addEventListener('pointerdown', function (event) { pressedOn = event.target; }, true);
    document.addEventListener('mousedown', function (event) { pressedOn = event.target; }, true);

    document.addEventListener('click', function (event) {
        var input = event.target;
        var began = pressedOn;
        pressedOn = null;
        if (!isPickerField(input) || input.disabled || input.readOnly) { return; }
        if (began !== input || event.detail === 0) { return; }           // forwarded from a <label>, or not a pointer click on the field
        if (typeof input.showPicker !== 'function') { return; }          // fallback: the native icon still works
        if (onIcon(input, event)) { return; }                            // the browser handles its own icon
        try { input.showPicker(); } catch (ignored) { /* already open, or not allowed right now: the icon still works */ }
    });
})();
