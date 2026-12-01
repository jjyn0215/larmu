/* Larmu: this browser's light/dark choice, applied before the page paints (a blocking script in <head>; the CSP allows
   scripts from the site only, so it is not inline). No choice: the system's (theme/web.css). Kept in theme/scheme.ts. */
(function () {
  try {
    var s = localStorage.getItem('larmu.scheme');
    if (s === 'light' || s === 'dark') document.documentElement.setAttribute('data-scheme', s);
  } catch (e) { /* storage unavailable: the system's choice */ }
})();
