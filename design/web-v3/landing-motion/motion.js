const hero = document.querySelector('.hero');
const replay = document.querySelector('.replay');
const themeButton = document.querySelector('.theme-button');
const motion = matchMedia('(prefers-reduced-motion: reduce)');
const darkScheme = matchMedia('(prefers-color-scheme: dark)');

function syncTheme() {
  const override = document.documentElement.dataset.theme;
  const dark = override ? override === 'dark' : darkScheme.matches;
  themeButton.setAttribute('aria-pressed', String(dark));
}

themeButton.hidden = false;
syncTheme();
darkScheme.addEventListener('change', syncTheme);
themeButton.addEventListener('click', () => {
  const dark = themeButton.getAttribute('aria-pressed') === 'true';
  document.documentElement.dataset.theme = dark ? 'light' : 'dark';
  syncTheme();
});

if ('IntersectionObserver' in window) {
  let inView = false;
  let frame = 0;

  const canPlay = () => inView && !document.hidden && !motion.matches;

  function stop() {
    cancelAnimationFrame(frame);
    frame = 0;
    hero.classList.remove('is-playing');
  }

  function play() {
    if (!canPlay()) return;
    stop();
    // Leave one static painted frame before starting or replaying the effect.
    frame = requestAnimationFrame(() => {
      frame = requestAnimationFrame(() => {
        frame = 0;
        if (!canPlay()) return;
        hero.classList.add('has-played', 'is-playing');
      });
    });
  }

  function syncMotion() {
    replay.hidden = motion.matches;
    if (!canPlay()) stop();
    else if (!hero.classList.contains('has-played') && !frame) play();
  }

  const observer = new IntersectionObserver(([entry]) => {
    inView = entry.isIntersecting;
    syncMotion();
  }, { threshold: .12 });

  hero.addEventListener('animationend', (event) => {
    if (event.animationName === 'dawn') stop();
  });
  replay.addEventListener('click', play);
  document.addEventListener('visibilitychange', syncMotion);
  motion.addEventListener('change', syncMotion);
  observer.observe(hero);
  syncMotion();
}
