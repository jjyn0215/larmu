// Larmu landing, second prototype: page shell, words, theme, and when to bring in the 3D stage. three.js is a separate
// chunk loaded after the page is idle (or on the first scroll), so the first paint is the text and a pre-rendered still.
import './fonts.css';
import './style.css';
import './posters/posters.css';

const root = document.documentElement;
const params = new URLSearchParams(location.search);
const reduceMQ = matchMedia('(prefers-reduced-motion: reduce)');
const darkMQ = matchMedia('(prefers-color-scheme: dark)');

const SITE = 'https://larmu.app';
const WORDS = {
  ko: {
    title: 'Larmu - 그룹 알람', skip: '본문으로 건너뛰기', langSwitch: 'English', login: '로그인', dark: '어두운 화면',
    h1a: '그룹 알람 시간을', h1b: '함께 정하세요', lead: '웹에서 일정을 관리하고 Android에서 알람을 받아요.', start: '웹에서 일정 관리',
    c1a: '같은 시각에', c1b: '함께 울려요', c1p: '가족, 스터디, 러닝 모임의 알람 시간을 한곳에서 맞춰요.',
    c2a: '받을 알람만', c2b: '켜세요', s1: 'Android에서 그룹을 만들고 초대 링크를 보내세요.', s2: '가입한 멤버는 받을 알람을 직접 켜요.',
    c3a: '일정은 웹에서', c3b: '관리해요', c3p: '알람 이름, 시각, 다음 울림을 한 화면에서 봐요.',
    fa: 'Android에서', fb: '알람 받기', androidShort: '비공개 테스트 중이에요.', support: '지원',
    footLabel: '사이트 안내', terms: '이용약관', privacy: '개인정보처리방침',
    d0: '07:00 출근 준비 알람이 울리는 Android 화면',
    d1: '같은 07:00 알람이 동시에 울리는 휴대폰 세 대',
    d2: '우리 가족 그룹의 07:00 기상 알람 스위치가 켜지는 화면',
    d3: '웹 일정 목록에서 07:00 출근 준비를 고르고, 옆 휴대폰에서 같은 알람이 울리는 장면',
  },
  en: {
    title: 'Larmu - Group alarms', skip: 'Skip to main content', langSwitch: '한국어', login: 'Sign in', dark: 'Dark mode',
    h1a: 'Set a shared', h1b: 'alarm time', lead: 'Manage schedules on the web and get alarms on Android.', start: 'Manage schedules',
    c1a: 'One time,', c1b: 'every phone rings', c1p: 'One wake-up time for your family, study group or running club.',
    c2a: 'Choose which', c2b: 'alarms to receive', s1: 'Create a group on Android and send an invite link.', s2: 'After joining, members turn on the alarms they want.',
    c3a: 'Manage schedules', c3b: 'on the web', c3p: 'See each alarm’s name, time and next ring in one list.',
    fa: 'Get alarms', fb: 'on Android', androidShort: 'The Android app is in closed testing.', support: 'Support',
    footLabel: 'Site links', terms: 'Terms', privacy: 'Privacy',
    d0: 'An Android ringing screen for a 07:00 alarm',
    d1: 'Three phones ringing for the same 07:00 alarm at once',
    d2: 'A group alarm’s switch turning on in the Family group',
    d3: 'The 07:00 alarm selected in the web schedule list, with a phone beside it ringing for the same alarm',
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
  document.querySelectorAll('[data-href]').forEach((el) => { el.href = href(el.dataset.href); });
  langBtn.lang = lang === 'ko' ? 'en' : 'ko';
  stage?.setLang(lang);
}

let themePick = ['light', 'dark'].includes(params.get('theme')) ? params.get('theme') : null;
const isDark = () => (themePick ? themePick === 'dark' : darkMQ.matches);
const themeBtn = document.querySelector('.theme-btn');
const langBtn = document.querySelector('.lang-btn');
function applyTheme() {
  if (themePick) root.dataset.theme = themePick; else delete root.dataset.theme;
  root.toggleAttribute('data-dark', isDark());
  themeBtn.setAttribute('aria-pressed', String(isDark()));
}

function webglOK() {
  try {
    const c = document.createElement('canvas');
    return !!(c.getContext('webgl2') || c.getContext('webgl'));
  } catch { return false; }
}

// 3D only with WebGL and motion allowed; otherwise each chapter shows its still beside the text (`.static`).
const poster = params.get('poster');
const use3d = webglOK() && !reduceMQ.matches && !params.has('static');
root.classList.add(use3d || poster ? 'has3d' : 'static');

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
  // Capture helper for scripts/posters.mjs: ?poster=hero|ch1..ch4 renders that chapter's resting frame alone.
  root.classList.add('poster-mode');
  const chapters = { hero: { t: 0, objects: ['A'] }, ch1: { t: 1, objects: ['A', 'B', 'C'] }, ch2: { t: 2, objects: ['A'] }, ch3: { t: 3, objects: ['A', 'W'] }, ch4: { t: 4, objects: ['A'] } };
  const { createStage } = await import('./stage3d.js');
  const out = await createStage({ canvas: document.querySelector('.gl'), story: document.getElementById('story'), lang, poster: chapters[poster] });
  window.__poster = { rect: out.rect, png: out.canvas.toDataURL('image/png') };
}

themeBtn.hidden = false;
langBtn.hidden = false;
themeBtn.addEventListener('click', () => { themePick = isDark() ? 'light' : 'dark'; applyTheme(); });
darkMQ.addEventListener('change', () => { if (!themePick) applyTheme(); });
langBtn.addEventListener('click', () => { lang = lang === 'ko' ? 'en' : 'ko'; applyLang(); });
reduceMQ.addEventListener('change', () => { if (reduceMQ.matches) location.reload(); });
applyTheme();
applyLang();

if (poster) {
  posterMode();
} else if (use3d) {
  const start = () => { loadStage(); };
  const idle = window.requestIdleCallback || ((cb) => setTimeout(cb, 600));
  if (document.readyState === 'complete') idle(start, { timeout: 2500 });
  else window.addEventListener('load', () => idle(start, { timeout: 2500 }), { once: true });
  window.addEventListener('scroll', start, { once: true, passive: true });
}
