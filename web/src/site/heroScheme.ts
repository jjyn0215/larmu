/**
 * The hero's dark sources answer the system's choice (`media="(prefers-color-scheme: dark)…"`, scripts/site-pages.mjs), so a
 * page fetches one hero picture. A choice pinned in this browser (`data-scheme`, public/scheme.js) is not something a media
 * query can see: as the page starts, pinned light drops the dark sources and pinned dark makes them match whatever the system
 * says. Only a pinned choice that differs from the system's fetches the picture again.
 */
export function pinHeroScheme(doc: Document, scheme: string | null = doc.documentElement.getAttribute('data-scheme')): void {
  if (scheme !== 'light' && scheme !== 'dark') return;
  for (const source of doc.querySelectorAll<HTMLSourceElement>('source[data-dark]')) {
    if (scheme === 'light') source.remove();
    else source.media = source.media.replace('(prefers-color-scheme: dark)', 'all');
  }
}
