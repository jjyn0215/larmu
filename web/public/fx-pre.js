/* Larmu landing text effects experiment (design/landing-text-fx): before the first paint, marks the effects asked for in
   `?fx=` that start with their text hidden (landing.css hides it until the effect has prepared it). Linked only by the dev
   server and builds with VITE_LANDING_FX=1 (site-pages.mjs FX_PRE_SCRIPT). With reduced motion nothing moves, so nothing is
   marked. */
(function () {
  try {
    var asked = new URLSearchParams(location.search).get('fx');
    if (asked === null || matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    var list = asked === 'all' ? ['lines', 'roll'] : asked.split(',');
    for (var i = 0; i < list.length; i++) if (list[i] === 'lines' || list[i] === 'roll') document.documentElement.classList.add('fx-' + list[i]);
  } catch (e) { /* the effects start late instead */ }
})();
