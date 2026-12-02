import { test } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { dictionaries } from '../scripts/gen-strings.mjs';

/*
 * The sharing picture of a language's site pages (public/site/og-<lang>.jpg, 1200 × 630): the same card as og-ko and og-en —
 * the site's header, the headline, the lead and the button, beside the schedules page as that language shows it. Only when
 * asked: `LARMU_OG=ja pnpm -C web exec playwright test og-image` (larmu-heavy). Strings come from the contract, so a fixed
 * translation is a new run.
 */
const LANGS = (process.env.LARMU_OG ?? '').split(',').map((s) => s.trim()).filter(Boolean);
const json = (path: string) => JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8'));
const strings = json('../../ui-contract/i18n/strings.json') as Record<string, { ko: string; en: string }>;
const languages: { id: string; native: string }[] = json('../../ui-contract/i18n/languages.json');
const mark = json('../src/brandMark.json');
const esc = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
/** The mock's alarm and group names in the card's language (data, not contract text). */
const NAMES: Record<string, Record<string, string>> = {
  ja: { '스터디 접속': '勉強会に接続', '새벽 스터디': '早朝勉強会', '한강 러닝 집합': 'ランニング集合', '토요 러닝 크루': '土曜ランニングクラブ', '출근 준비': '出勤の準備',
    '가족 아침 식사': '家族の朝ごはん', '우리 가족': 'うちの家族', 'LA 팀 회의': 'LAチーム会議', '주말 늦잠': '週末の朝寝坊', '주말 장보기': '週末の買い出し' },
};

for (const lang of LANGS) {
  test(`og-${lang}.jpg`, async ({ page }) => {
    const dict: Record<string, string> = lang === 'ko' || lang === 'en'
      ? Object.fromEntries(Object.entries(strings).map(([k, v]) => [k, v[lang]])) : dictionaries({ drafts: true })[lang];
    const t = (key: string) => esc(dict[key]);
    // The schedules page in that language (the mock API), as the card's picture.
    await page.addInitScript((l) => { localStorage.setItem('larmu.lang', l); }, lang);
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.goto('/schedules?mock=1');
    await page.getByRole('heading', { level: 1 }).waitFor();
    await page.waitForTimeout(400);
    // The mock API's alarm names are Korean: the picture shows names of the card's language.
    await page.evaluate((names) => {
      const walk = document.createTreeWalker(document.querySelector('.sched-panel')!, NodeFilter.SHOW_TEXT);
      for (let n = walk.nextNode(); n; n = walk.nextNode()) if (n.nodeValue && names[n.nodeValue.trim()]) n.nodeValue = names[n.nodeValue.trim()];
    }, NAMES[lang] ?? {});
    const shot = (await page.locator('.sched-panel').screenshot()).toString('base64');
    // The header's language as the site shows it with three languages or more: this one's name and the menu's arrow.
    const current = languages.find((l) => l.id === lang)!.native;
    const logo = `<svg viewBox="${mark.viewBox}" width="28" height="28"><path fill="#211D19" d="${mark.bells}"/>` +
      `<path d="${mark.legs}" fill="none" stroke="#211D19" stroke-width="2.2" stroke-linecap="round"/><circle fill="#211D19" cx="${mark.face.cx}" cy="${mark.face.cy}" r="${mark.face.r}"/>` +
      `<path fill="#FFD3B0" d="${mark.sun}"/><path d="${mark.hands}" fill="none" stroke="#FBF9F6" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
    await page.setViewportSize({ width: 1200, height: 630 });
    await page.setContent(`<!doctype html><html lang="${lang}"><head><meta charset="utf-8"><style>
      * { box-sizing: border-box; margin: 0; }
      body { width: 1200px; height: 630px; background: #FBF9F6; color: #211D19; font-family: system-ui, 'Noto Sans JP', 'Noto Sans KR', sans-serif; overflow: hidden; }
      header { height: 64px; padding: 0 40px; display: flex; align-items: center; gap: 10px; border-bottom: 1px solid #E4DED7; }
      header b { font-size: 19px; } header .sp { flex: 1; }
      header .lang { font-size: 16px; color: #615A52; margin-right: 22px; }
      header .login { font-size: 15px; font-weight: 600; border: 1px solid #211D19; border-radius: 8px; padding: 11px 14px; }
      main { display: flex; align-items: center; gap: 40px; padding: 0 40px; height: 566px; }
      .hero { width: 500px; } h1 { font-size: 50px; line-height: 1.25; font-weight: 700; letter-spacing: -0.01em; word-break: auto-phrase; text-wrap: balance; }
      p { margin-top: 22px; font-size: 19px; line-height: 1.5; color: #615A52; word-break: auto-phrase; }
      .btn { display: inline-block; margin-top: 30px; background: #FFD3B0; border-radius: 8px; padding: 16px 24px; font-size: 18px; font-weight: 700; }
      .pic { flex: 1; border: 1px solid #E4DED7; border-radius: 14px; background: #fff; overflow: hidden; }
      .pic img { display: block; width: 100%; }
    </style></head><body><header>${logo}<b>Larmu</b><span class="sp"></span><span class="lang">${esc(current)} <svg width="14" height="14" viewBox="0 0 24 24"><path d="M6 9l6 6 6-6" fill="none" stroke="#615A52" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg></span><span class="login">${t('web.site.login')}</span></header>
      <main><div class="hero"><h1>${t('web.site.hero.title')}</h1><p>${t('web.landing.hero.lead')}</p><span class="btn">${t('web.site.start')}</span></div>
      <div class="pic"><img src="data:image/png;base64,${shot}" alt=""></div></main></body></html>`);
    await page.evaluate(() => document.fonts.ready);
    await page.screenshot({ path: new URL(`../public/site/og-${lang}.jpg`, import.meta.url).pathname, type: 'jpeg', quality: 86 });
  });
}
