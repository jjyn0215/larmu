const area = document.querySelector('.hero-area');
const sun = area.querySelector('.sun-path');
const light = area.querySelector('.pointer-light');
const motionButton = area.querySelector('.motion-control');
const themeButton = document.querySelector('.theme-button');
const systemDark = matchMedia('(prefers-color-scheme: dark)');
const reduce = matchMedia('(prefers-reduced-motion: reduce)');
const finePointer = matchMedia('(any-hover: hover) and (any-pointer: fine)');
const root = document.documentElement;
const hour = new Date().getHours();

root.dataset.phase = hour < 5 || hour >= 21 ? 'night' : hour < 8 ? 'dawn' : hour < 17 ? 'morning' : 'dusk';

let themeOverride;
function syncTheme() {
  const dark = themeOverride ? themeOverride === 'dark' : systemDark.matches;
  root.dataset.theme = dark ? 'dark' : 'light';
  themeButton.setAttribute('aria-pressed', String(dark));
}

themeButton.hidden = false;
themeButton.addEventListener('click', () => {
  themeOverride = root.dataset.theme === 'dark' ? 'light' : 'dark';
  syncTheme();
});
systemDark.addEventListener('change', syncTheme);
syncTheme();

if ('IntersectionObserver' in window) {
  const sections = document.querySelectorAll('.reveal-section');
  const visibleSections = new Set();
  const revealed = new WeakSet();
  let inView = false;
  let paused = false;
  let live = false;
  let entered = false;
  let frame = 0;
  let entryFrame = 0;
  let previousFrame = 0;
  let heroTop = 0;
  let heroLeft = 0;
  let lastSunY;
  let pointerIn = false;
  let x = 0;
  let y = 0;
  let targetX = 0;
  let pointerClientY = 0;

  function measureHero() {
    const rect = area.getBoundingClientRect();
    heroTop = rect.top + scrollY;
    heroLeft = rect.left;
  }

  function queueFrame() {
    if (live && !frame) frame = requestAnimationFrame(render);
  }

  function render(time) {
    frame = 0;
    const sunY = -Math.min(104, Math.max(0, scrollY - heroTop) * .22);
    if (sunY !== lastSunY) {
      sun.style.transform = `translate3d(0, ${sunY}px, 0)`;
      lastSunY = sunY;
    }
    if (!pointerIn) return;

    const targetY = pointerClientY + scrollY - heroTop;
    const elapsed = previousFrame ? Math.min(34, time - previousFrame) : 16.7;
    const ease = 1 - Math.exp(-elapsed / 135);
    const moving = Math.hypot(targetX - x, targetY - y) > .55;
    x = moving ? x + (targetX - x) * ease : targetX;
    y = moving ? y + (targetY - y) * ease : targetY;
    light.style.transform = `translate3d(${x.toFixed(2)}px, ${y.toFixed(2)}px, 0)`;
    previousFrame = moving ? time : 0;
    if (moving) queueFrame();
  }

  function clearPointer() {
    pointerIn = false;
    previousFrame = 0;
    area.classList.remove('pointer-present');
  }

  function movePointer(event) {
    if (!live || !finePointer.matches || event.pointerType !== 'mouse') return;
    targetX = event.clientX - heroLeft;
    pointerClientY = event.clientY;
    if (!pointerIn) {
      x = targetX;
      y = pointerClientY + scrollY - heroTop;
      light.style.transform = `translate3d(${x}px, ${y}px, 0)`;
      pointerIn = true;
      area.classList.add('pointer-present');
    }
    queueFrame();
  }

  function revealSections(allowed) {
    for (const section of sections) {
      if (!allowed || !visibleSections.has(section)) {
        section.classList.remove('is-revealing');
      } else if (!revealed.has(section)) {
        revealed.add(section);
        section.classList.add('is-revealing');
      }
    }
  }

  function sync() {
    const reduced = reduce.matches;
    const allowed = !document.hidden && !paused && !reduced;
    live = allowed && inView;
    area.classList.toggle('can-animate', !reduced);
    area.classList.toggle('is-live', live);
    motionButton.hidden = reduced;
    motionButton.textContent = paused ? '모션 재생' : '모션 일시 정지';

    if (live) {
      if (!entered && !entryFrame) {
        entryFrame = requestAnimationFrame(() => {
          entryFrame = requestAnimationFrame(() => {
            entryFrame = 0;
            if (!live) return;
            entered = true;
            area.classList.add('is-entering');
          });
        });
      }
      queueFrame();
    } else {
      cancelAnimationFrame(frame);
      cancelAnimationFrame(entryFrame);
      frame = 0;
      entryFrame = 0;
      area.classList.remove('is-entering');
      clearPointer();
    }

    if (reduced) {
      sun.style.removeProperty('transform');
      light.style.removeProperty('transform');
      lastSunY = undefined;
    }
    revealSections(allowed);
  }

  const observer = new IntersectionObserver(entries => {
    for (const entry of entries) {
      if (entry.target === area) {
        inView = entry.isIntersecting && entry.intersectionRatio >= .06;
      } else if (entry.isIntersecting && entry.intersectionRatio >= .06) {
        visibleSections.add(entry.target);
      } else {
        visibleSections.delete(entry.target);
      }
    }
    sync();
  }, { threshold: [0, .06] });

  area.addEventListener('animationend', event => {
    if (event.animationName === 'word-rise' && event.target.classList.contains('word-5')) {
      area.classList.remove('is-entering');
    }
  });
  for (const section of sections) {
    section.addEventListener('animationend', event => {
      if (event.animationName === 'section-rise') section.classList.remove('is-revealing');
    });
    observer.observe(section);
  }
  area.addEventListener('pointermove', movePointer, { passive: true });
  area.addEventListener('pointerleave', clearPointer);
  finePointer.addEventListener('change', clearPointer);
  window.addEventListener('scroll', queueFrame, { passive: true });
  window.addEventListener('resize', () => {
    measureHero();
    queueFrame();
  });
  document.addEventListener('visibilitychange', sync);
  reduce.addEventListener('change', sync);
  motionButton.addEventListener('click', () => {
    paused = !paused;
    sync();
  });

  measureHero();
  observer.observe(area);
  sync();
}
