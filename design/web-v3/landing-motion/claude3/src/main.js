// Larmu landing, prototype 3: page shell, words, the floating bar, smooth scrolling, and when to bring in the 3D stage.
// three.js is its own chunk, loaded after the page is idle (or on the first scroll); the first paint is text and a still.
import Lenis from 'lenis';
import 'virtual:sky.css';
import './fonts.css';
import './style.css';
import './posters/posters.css';
import playKo from './badges/google-play-ko.png';
import playEn from './badges/google-play-en.png';

const root = document.documentElement;
const params = new URLSearchParams(location.search);
const reduceMQ = matchMedia('(prefers-reduced-motion: reduce)');
const darkMQ = matchMedia('(prefers-color-scheme: dark)');

const SITE = 'https://larmu.app';
/** Download targets that do not exist yet (README lists them): they stay `#` until the store page and files are up. */
const LINKS = { play: '#', deb: '#', appimage: '#' };

const WORDS = {
  ko: {
    title: 'Larmu - 그룹 알람', meta: '가족, 스터디, 러닝 모임의 알람 시간을 한곳에서 맞추는 그룹 알람이에요. 받을 알람은 각자 골라요.',
    skip: '본문으로 건너뛰기', langSwitch: 'EN', login: '로그인', dark: '어두운 화면', navLabel: '페이지 안내',
    navFeatures: '기능', navStart: '시작하기', navDownload: '다운로드', navFaq: '자주 묻는 질문',
    h1a: '그룹 알람 시간을', h1b: '함께 정하세요', lead: '한 번 정한 알람이 멤버 각자의 휴대폰에서 같은 시각에 울려요.',
    openWeb: '웹에서 열기', playAlt: 'Google Play에서 다운로드',
    c1a: '같은 시각에', c1b: '함께 울려요', c1p: '그룹 알람은 참여한 멤버의 휴대폰마다 따로 예약돼서, 정한 시각에 모두 함께 울려요.',
    c2a: '받을 알람만', c2b: '켜세요', c2p: '그룹에 들어가도 알람은 꺼진 채로 시작해요. 알람마다 내가 받을지 직접 골라요.',
    c3a: '끄는 건', c3b: '각자', c3p: '해제와 스누즈는 기본으로 내 기기에만 적용돼요. 서로 허락한 멤버끼리만 함께 끌 수 있어요.',
    c3n: '해제를 공개한 멤버의 현황은 그룹에서 봐요.',
    c4a: '인터넷이 끊겨도', c4b: '울려요', c4p: '알람은 휴대폰 안에 예약돼요. 비행기 모드에서도, 휴대폰을 다시 켠 뒤에도 제시간에 울려요.',
    c4n: '처음에는 1분 시험 알람으로 소리를 확인해요.',
    c5a: '일정은 웹에서', c5b: '관리해요', c5p: 'PC 브라우저에서 알람을 만들고 고치면 멤버 휴대폰에 반영돼요. 탭을 열어 두면 브라우저도 함께 울려요.',
    c6a: '시작은', c6b: '세 단계',
    s1t: '그룹 만들기', s1: 'Android 앱에서 그룹을 만들어요.',
    s2t: '초대 링크 보내기', s2: '받은 사람은 앱이나 웹에서 들어와요.',
    s3t: '받을 알람 켜기', s3: '멤버마다 받을 알람을 직접 켜요.',
    c7: '이런 아침에 써요',
    sc1: '가족 아침 식사', sc1w: '매일', sc1p: '평일 알람과 주말 알람을 따로 두고, 식구마다 받을 알람만 켜요.',
    sc2: '새벽 스터디', sc2w: '평일', sc2p: '시작 시간을 바꾸면 모두의 휴대폰에 새 시각으로 다시 예약돼요.',
    sc3: '러닝 모임', sc3w: '토요일', sc3p: '해제를 공개한 멤버끼리 누가 알람을 껐는지 봐요.',
    dl: 'Larmu 받기', pfAndroid: 'Android 10 이상', pfWebName: '웹',
    pfLinux: 'Ubuntu 22.04, Debian 12, Fedora 40 이상 (x86_64). 켜 둔 PC에서 함께 울려요.',
    pfWeb: 'PC 브라우저에서 바로 써요. 탭을 열어 두면 함께 울려요.',
    planT: '무료', plan: '알람 받는 기기 3대, 울리는 웹 브라우저 1개까지',
    faqTitle: '자주 묻는 질문',
    q1: '로그인 없이 쓸 수 있나요?', a1: '내 알람은 로그인 없이 바로 써요. 그룹을 만들거나 들어갈 때만 Google 계정으로 로그인해요.',
    q2: '인터넷이 끊기면 어떻게 되나요?', a2: 'Android 앱은 알람을 휴대폰에 예약해 두어서 그대로 울려요. 휴대폰이 꺼져 있거나 앱을 강제로 종료했다면 울릴 수 없어요.',
    q3: '다른 멤버가 내 알람을 끌 수 있나요?', a3: '알람마다 내가 허락해야 해요. 처음에는 꺼져 있고, 언제든 거둘 수 있어요.',
    q4: 'PC에서도 울리나요?', a4: '웹은 이 브라우저에서 울리기를 켜고 탭을 열어 두면, Linux 앱은 PC가 켜져 있으면 울려요. 제시간 울림은 Android 앱이 맡아요.',
    q5: '요금이 있나요?', a5: '무료로 알람 받는 기기 3대와 울리는 웹 브라우저 1개까지 쓸 수 있어요.',
    footLabel: '사이트 안내', terms: '이용약관', privacy: '개인정보처리방침', support: '지원',
    legal: 'Google Play 및 Google Play 로고는 Google LLC의 상표입니다.',
    d0: '07:00 출근 준비 알람이 울리는 Android 화면',
    d1: '같은 07:00 알람이 동시에 울리는 휴대폰 세 대',
    d2: '우리 가족 그룹의 07:00 기상 알람 스위치가 켜지는 화면',
    d3: '세 휴대폰이 울리다가 가운데 휴대폰만 멈추고 오늘 화면으로 돌아가며, 나머지는 계속 울리는 장면',
    d4: '연결되면 전송이라고 표시된 채 울리는 알람 화면',
    d5: '웹 일정 목록에서 07:00 출근 준비를 고르고, 옆 휴대폰에서 같은 알람이 울리는 장면',
    d6: '그룹 만들기, 멤버 목록, 알람 참여 스위치 화면을 띄운 휴대폰 세 대',
    d8: '뒷면이 보이도록 돌아선 휴대폰',
  },
  en: {
    title: 'Larmu - Group alarms', meta: 'Group alarms that set one wake-up time for your family, study group or running club. Everyone picks what rings for them.',
    skip: 'Skip to main content', langSwitch: '한국어', login: 'Sign in', dark: 'Dark mode', navLabel: 'On this page',
    navFeatures: 'Features', navStart: 'Get started', navDownload: 'Download', navFaq: 'FAQ',
    h1a: 'Set a shared', h1b: 'alarm time', lead: 'One alarm, set together, rings on every member’s phone at the same moment.',
    openWeb: 'Open on the web', playAlt: 'Get it on Google Play',
    c1a: 'One time,', c1b: 'every phone rings', c1p: 'A group alarm is scheduled on each member’s own phone, so they all ring at the time you set.',
    c2a: 'Choose which', c2b: 'alarms to receive', c2p: 'Joining a group turns nothing on. You decide, alarm by alarm, what rings for you.',
    c3a: 'Dismiss', c3b: 'your own', c3p: 'Dismiss and snooze reach only your own devices by default. Members can dismiss together only if they allow it.',
    c3n: 'See dismissals from members who choose to share them.',
    c4a: 'Rings with', c4b: 'no connection', c4p: 'Alarms are scheduled on the phone itself. They ring in airplane mode and after a restart.',
    c4n: 'A one-minute test alarm checks the sound first.',
    c5a: 'Manage schedules', c5b: 'on the web', c5p: 'Create and edit alarms in a desktop browser and they reach members’ phones. Keep the tab open and the browser rings too.',
    c6a: 'Start in', c6b: 'three steps',
    s1t: 'Create a group', s1: 'Make one in the Android app.',
    s2t: 'Send the invite link', s2: 'People join in the app or on the web.',
    s3t: 'Turn on alarms', s3: 'Each member turns on the alarms they want.',
    c7: 'Made for mornings like these',
    sc1: 'Family breakfast', sc1w: 'Every day', sc1p: 'Keep weekday and weekend alarms apart. Each person turns on only theirs.',
    sc2: 'Dawn study', sc2w: 'Weekdays', sc2p: 'Move the start time and every phone reschedules to the new one.',
    sc3: 'Running club', sc3w: 'Saturdays', sc3p: 'Members who share it can see who has dismissed.',
    dl: 'Get Larmu', pfAndroid: 'Android 10 or later', pfWebName: 'Web',
    pfLinux: 'Ubuntu 22.04, Debian 12, Fedora 40 or later (x86_64). Rings while the PC is on.',
    pfWeb: 'Use it in a desktop browser. Rings while the tab is open.',
    planT: 'Free', plan: 'up to 3 devices that receive alarms and 1 browser that rings',
    faqTitle: 'Questions',
    q1: 'Can I use it without signing in?', a1: 'Your own alarms work without an account. Sign in with Google only to create or join a group.',
    q2: 'What happens without a connection?', a2: 'The Android app keeps alarms scheduled on the phone, so they still ring. A phone that is off, or an app that was force-stopped, cannot ring.',
    q3: 'Can another member dismiss my alarm?', a3: 'Only if you allow it, alarm by alarm. It starts off, and you can take it back any time.',
    q4: 'Does it ring on a PC?', a4: 'The web rings while its tab is open with ringing turned on, the Linux app while the PC is on. On-time alarms are the Android app’s job.',
    q5: 'Is it free?', a5: 'Yes, for up to 3 devices that receive alarms and 1 browser that rings.',
    footLabel: 'Site links', terms: 'Terms', privacy: 'Privacy', support: 'Support',
    legal: 'Google Play and the Google Play logo are trademarks of Google LLC.',
    d0: 'An Android ringing screen for a 07:00 alarm',
    d1: 'Three phones ringing for the same 07:00 alarm at once',
    d2: 'A group alarm’s switch turning on in the Family group',
    d3: 'Three phones ringing; the middle one is dismissed and goes back to its Today screen while the others keep ringing',
    d4: 'An alarm ringing with “sends when connected” under its buttons',
    d5: 'The 07:00 alarm selected in the web schedule list, with a phone beside it ringing for the same alarm',
    d6: 'Three phones showing group creation, the member list and an alarm’s participation switch',
    d8: 'A phone turned to show its back',
  },
};
let lang = params.get('lang') === 'en' ? 'en' : 'ko';
let stage = null;

function href(key) {
  if (key === 'login') return `${SITE}/login?lang=${lang}`;
  return `${SITE}${lang === 'en' ? '/en' : ''}/${key}/`;
}

function applyLang() {
  const w = WORDS[lang];
  root.lang = lang;
  document.title = w.title;
  document.querySelectorAll('[data-t]').forEach((el) => { el.textContent = w[el.dataset.t]; });
  document.querySelectorAll('[data-t-label]').forEach((el) => el.setAttribute('aria-label', w[el.dataset.tLabel]));
  document.querySelectorAll('[data-t-alt]').forEach((el) => { el.alt = w[el.dataset.tAlt]; });
  document.querySelectorAll('[data-t-content]').forEach((el) => el.setAttribute('content', w[el.dataset.tContent]));
  document.querySelectorAll('[data-href]').forEach((el) => { el.href = href(el.dataset.href); });
  document.querySelectorAll('[data-link]').forEach((el) => { el.href = LINKS[el.dataset.link]; });
  document.querySelectorAll('[data-badge]').forEach((img) => {
    img.src = lang === 'en' ? playEn : playKo;
    img.width = lang === 'en' ? 564 : 646;
    img.height = lang === 'en' ? 168 : 192;
  });
  langBtn.lang = lang === 'ko' ? 'en' : 'ko';
  stage?.setLang(lang);
}

// The moon button is the app's "always dark": every section under the night sky with light text. It starts on when the
// system is dark, like the app's default.
let themePick = ['light', 'dark'].includes(params.get('theme')) ? params.get('theme') : null;
const isDark = () => (themePick ? themePick === 'dark' : darkMQ.matches);
const themeBtn = document.querySelector('.theme-btn');
const langBtn = document.querySelector('.lang-btn');
function applyTheme() {
  root.toggleAttribute('data-always-dark', isDark());
  root.toggleAttribute('data-dark', isDark());
  themeBtn.setAttribute('aria-pressed', String(isDark()));
  skyState(true);
  barState();
}

function webglOK() {
  try {
    const c = document.createElement('canvas');
    return !!(c.getContext('webgl2') || c.getContext('webgl'));
  } catch { return false; }
}

const poster = params.get('poster');
const moving = !reduceMQ.matches && !params.has('static');
const use3d = webglOK() && moving;
root.classList.add(use3d || poster ? 'has3d' : 'static');
if (moving) root.classList.add('motion');

/* The bar: full width and clear over the top of the page; once the page moves it gathers into the app's glass tab bar.
   It takes the text tone of the section under it. */
const bar = document.querySelector('.bar');
const sections = [...document.querySelectorAll('main [data-sky], .foot[data-sky]')];
function barState() {
  bar.toggleAttribute('data-scrolled', window.scrollY > 24);
  const probe = 40;
  const under = sections.find((el) => { const r = el.getBoundingClientRect(); return r.top <= probe && r.bottom > probe; });
  const tone = root.hasAttribute('data-always-dark') ? 'dark' : under?.dataset.tone || 'dark';
  if (bar.dataset.tone !== tone) bar.dataset.tone = tone;
}

/* The sky: as a section comes up, the fixed sky cross-fades from the stage before it to its stage (opacity of the upper
   layer only; a layer's stage changes only when the pair changes). The fade runs while the section's top crosses the
   middle band of the screen, where the texts of both sections are mostly out of view. */
const skyA = document.querySelector('.sky-layer:not(.sky-next)');
const skyB = document.querySelector('.sky-next');
const narrowMQ = matchMedia('(max-aspect-ratio: 11/10)');
let skyLast = '';
function skyState(force) {
  if (!moving) return;
  const vh = window.innerHeight;
  const [from, to] = narrowMQ.matches ? [0.85, 0.5] : [0.68, 0.34];
  let i = 0;
  for (let j = 1; j < sections.length; j++) if (sections[j].getBoundingClientRect().top <= from * vh) i = j;
  const cur = sections[i], prev = sections[Math.max(0, i - 1)];
  const top = cur.getBoundingClientRect().top;
  const k = i === 0 ? 1 : Math.min(1, Math.max(0, (from * vh - top) / ((from - to) * vh)));
  const e = k * k * (3 - 2 * k);
  const b = cur.dataset.sky, a = e >= 1 ? b : prev.dataset.sky;
  // The upper layer is drawn only while a fade is under way (otherwise it would double every paint of the sky).
  const fading = a !== b && e > 0;
  const key = `${a}|${b}|${fading ? e.toFixed(3) : 0}`;
  if (key === skyLast && !force) return;
  skyLast = key;
  if (skyA.dataset.sky !== a) skyA.dataset.sky = a;
  if (skyB.dataset.sky !== b) skyB.dataset.sky = b;
  skyB.style.opacity = fading ? e.toFixed(3) : '0';
  skyB.style.display = fading ? 'block' : 'none';
}

/* Chapter titles rise out of their line once, the first time they come into view. */
function reveals() {
  const items = document.querySelectorAll('.rise');
  if (!moving) { items.forEach((el) => el.classList.add('in')); return; }
  const io = new IntersectionObserver((entries) => {
    for (const e of entries) if (e.isIntersecting) { e.target.classList.add('in'); io.unobserve(e.target); }
  }, { rootMargin: '0px 0px -18% 0px' });
  items.forEach((el) => io.observe(el));
}

async function loadStage() {
  if (stage || loadStage.started) return;
  loadStage.started = true;
  const { createStage } = await import('./stage3d.js');
  stage = await createStage({
    canvas: document.querySelector('.gl'), story: document.getElementById('story'), lang,
    onReady: () => root.classList.add('gl-ready'),
  });
  window.__stage = stage;
}

async function posterMode() {
  // Capture helper for scripts/posters.mjs: ?poster=hero|ch1..ch8 renders that chapter's resting frame alone.
  root.classList.add('poster-mode');
  const chapters = {
    hero: { t: 0, objects: ['A'] }, ch1: { t: 1, objects: ['A', 'B', 'C'] }, ch2: { t: 2, objects: ['A'] },
    ch3: { t: 3, objects: ['A', 'B', 'C'] }, ch4: { t: 4, objects: ['A'] }, ch5: { t: 5, objects: ['A', 'W'] },
    ch6: { t: 6, objects: ['A', 'B', 'C'] }, ch8: { t: 8, objects: ['A'] },
  };
  const { createStage } = await import('./stage3d.js');
  const out = await createStage({ canvas: document.querySelector('.gl'), story: document.getElementById('story'), lang, poster: chapters[poster] });
  window.__poster = { rect: out.rect, png: out.canvas.toDataURL('image/png') };
}

themeBtn.hidden = false;
langBtn.hidden = false;
themeBtn.addEventListener('click', () => { themePick = isDark() ? 'light' : 'dark'; applyTheme(); });
darkMQ.addEventListener('change', () => { if (!themePick) applyTheme(); });
langBtn.addEventListener('click', () => { lang = lang === 'ko' ? 'en' : 'ko'; applyLang(); });
reduceMQ.addEventListener('change', () => location.reload());
applyTheme();
applyLang();
barState();
skyState(true);
window.addEventListener('scroll', () => { barState(); skyState(); }, { passive: true });
window.addEventListener('resize', () => { barState(); skyState(true); });
reveals();

// Smooth scrolling with a little inertia on wheels and trackpads (touch keeps the native scroll), so the scrubbed 3D
// follows the hand evenly. In-page links glide to their section.
if (moving && !poster) {
  const lenis = new Lenis({ lerp: 0.11, wheelMultiplier: 0.9, anchors: { offset: 0 }, autoRaf: true });
  window.__lenis = lenis;
}

if (poster) {
  posterMode();
} else if (use3d) {
  const start = () => { loadStage(); };
  const idle = window.requestIdleCallback || ((cb) => setTimeout(cb, 600));
  if (document.readyState === 'complete') idle(start, { timeout: 2500 });
  else window.addEventListener('load', () => idle(start, { timeout: 2500 }), { once: true });
  window.addEventListener('scroll', start, { once: true, passive: true });
}
