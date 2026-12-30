import { expect, test, type Page } from '@playwright/test';
import { readFileSync } from 'node:fs';

/*
 * Web v4 V8: the computed pass of the token lint (docs/web-v4-plan.md 1.1 and 6.1; the design source's
 * design/web-v4/tools/lint-tokens.mjs pass 2, moved here as planned; the static pass is scripts/lint-b2.mjs in test:gen).
 * Every v4 screen of the mock API, its open states (the editor, pickers, menus, dialogs) and the ring screen, at 1440 and
 * 390, light and dark: each shown element's computed colours (text, background, borders, outline, gradient and shadow
 * colours, SVG fill and stroke), font size and weight (where it holds text), padding, gap and corner radii must be values
 * the B2 tokens resolve to where the element is (generated/b2.css; a part that sets the tokens again — the ring screen's sky —
 * is judged against its own values). Not judged: the old screens' areas (`[data-v3]`, the v3 look kept until V9), text only
 * a screen reader gets (`.vh`), Google's mark (its brand colours) and the QR code (black on white, for any scanner).
 * A planted element with off-token values must be caught first, or the check is blind. Heavy: run at V8 and when a screen
 * changes much (plan 1.1).
 */
const TOKENS = [...new Set([...readFileSync(new URL('../../src/generated/b2.css', import.meta.url), 'utf8')
  .matchAll(/(--b2-[\w-]+)\s*:/g)].map((m) => m[1]))];
/** Values made of tokens on purpose (a sum the CSS writes out), allowed as the tokens are: where each comes from. */
const DERIVED = [
  'calc(var(--b2-control-h) + var(--b2-sp-2))', // ds.css `.li-r` under 720 px: a list item's second line starts under its text, after the lead
];
const G1 = '00000000-0000-4000-8000-000000000001';
const RING_USER = '00000000-0000-4000-8000-00000000a11c';

type State = { name: string; act(page: Page): Promise<unknown>; from?: number };
type Screen = { name: string; url(): string; ready(page: Page): Promise<unknown>; ring?: boolean; open?: State[] };
const heading = (p: Page) => p.getByRole('heading', { level: 1 }).first().waitFor();
const rows = (p: Page) => p.getByRole('list', { name: '일정' });
const SCREENS: Screen[] = [
  { name: 'sign-in', url: () => '/login?mock=out&ui=v4', ready: (p) => p.locator('main#main.lcard').waitFor() },
  {
    name: 'schedules', url: () => '/schedules?mock=1&ui=v4', ready: (p) => rows(p).waitFor(),
    open: [
      { name: 'editor', act: async (p) => { await rows(p).getByRole('button', { name: '출근 준비' }).click(); await p.locator('.insp.edit').waitFor(); } },
      { name: 'new alarm', act: async (p) => { await p.keyboard.press('n'); await p.locator('.insp.edit').waitFor(); } },
      { name: 'account menu', from: 600, act: (p) => p.getByRole('button', { name: /계정 메뉴$/ }).click() }, // in the sidebar (under 600: the account tab)
      { name: 'help', act: async (p) => {
        const banner = p.getByRole('banner').getByRole('button', { name: '도움말' });
        if (await banner.isVisible()) await banner.click();
        else { await p.getByRole('button', { name: /계정 메뉴$/ }).click(); await p.getByRole('menuitem', { name: '도움말' }).click(); }
        await p.getByRole('dialog', { name: '도움말' }).waitFor();
      } },
    ],
  },
  { name: 'week', url: () => '/schedules?mock=1&ui=v4&view=calendar', ready: (p) => p.locator('.wk-grid, .wk-day').first().waitFor() },
  { name: 'groups', url: () => '/groups?mock=1&ui=v4', ready: heading },
  {
    name: 'group status', url: () => `/groups?g=${G1}&mock=1&ui=v4`, ready: heading,
    open: [{ name: 'group menu', act: (p) => p.getByRole('button', { name: '우리 가족 더 보기' }).click() }],
  },
  {
    name: 'group members', url: () => `/groups?g=${G1}&tab=members&mock=1&ui=v4`, ready: heading,
    open: [{ name: 'role picker', act: (p) => p.getByRole('list', { name: '멤버와 권한' }).getByRole('button', { name: /^민아 역할/ }).click() }],
  },
  {
    name: 'group invites', url: () => `/groups?g=${G1}&tab=invites&mock=1&ui=v4`, ready: heading,
    open: [{ name: 'a new link', act: async (p) => { await p.getByRole('button', { name: '초대 링크 만들기' }).click(); await p.getByLabel('초대 링크 주소').waitFor(); } }],
  },
  { name: 'group alarms', url: () => `/groups?g=${G1}&tab=alarms&mock=1&ui=v4`, ready: heading },
  {
    name: 'devices', url: () => '/devices?mock=1&ui=v4', ready: heading,
    open: [
      { name: 'ringing steps', act: async (p) => {
        await p.getByRole('region', { name: '이 브라우저' }).getByRole('switch', { name: '이 브라우저에서 울리기' }).click();
        await p.getByRole('alertdialog', { name: '보조 알람이에요' }).waitFor();
      } },
      { name: 'sign-out question', act: (p) => p.getByRole('button', { name: '회사 PC에서 로그아웃' }).click() },
    ],
  },
  { name: 'account', url: () => '/account?mock=1&ui=v4', ready: heading },
  { name: 'invite', url: () => '/invite?mock=1&ui=v4#e2e-token-0123456789', ready: (p) => p.locator('.inv-card h2').waitFor() },
  {
    name: 'ring screen', url: () => `/schedules?mock=e2e&ringAt=${Date.now() - 20_000}&ui=v4`, ring: true,
    ready: (p) => p.getByRole('alertdialog', { name: '출근 준비' }).waitFor({ timeout: 15_000 }),
  },
];

type Found = [kind: string, element: string, value: string];
/** Each shown element's computed values outside the tokens; with the number of elements judged. */
const audit = (page: Page) => page.evaluate(({ tokens, derived }) => {
  const out: [string, string, string][] = [];
  const allowedBy = new Map<string, { color: Set<string>; len: Set<string>; fs: Set<string>; fw: Set<string>; radius: Set<string> }>();
  // The tokens a rule sets again below the root (`.toast { --b2-focus }`): their values tell one scope from another.
  const again = new Set<string>();
  const scan = (rules: CSSRuleList) => {
    for (const rule of Array.from(rules)) {
      if (rule instanceof CSSStyleRule && !/^(:root|html)\b/.test(rule.selectorText)) {
        for (const prop of Array.from(rule.style)) if (prop.startsWith('--b2-')) again.add(prop);
      }
      if ('cssRules' in rule && (rule as CSSGroupingRule).cssRules) scan((rule as CSSGroupingRule).cssRules);
    }
  };
  for (const sheet of Array.from(document.styleSheets)) { try { scan(sheet.cssRules); } catch { /* another origin's sheet */ } }
  for (const el of Array.from(document.querySelectorAll<HTMLElement>('[style*="--b2-"]'))) for (const prop of Array.from(el.style)) if (prop.startsWith('--b2-')) again.add(prop);
  const scoped = [...again];
  // The tokens' values where [el] is: one set per distinct set of values of the tokens set again.
  const allowed = (el: Element, cs: CSSStyleDeclaration) => {
    const key = scoped.map((n) => cs.getPropertyValue(n)).join('|');
    const known = allowedBy.get(key);
    if (known) return known;
    const host = document.createElement('div');
    host.style.cssText = 'position:absolute;visibility:hidden';
    const p = document.createElement('div');
    host.append(p);
    // Inside [el] (custom properties inherit), or its nearest ancestor that can hold a box (not an SVG part, a field or an image).
    let at: Element = el;
    while (at.parentElement && (at instanceof SVGElement || /^(INPUT|TEXTAREA|SELECT|OPTION|IMG|BR|HR|BUTTON|CANVAS|VIDEO|IFRAME)$/.test(at.tagName))) at = at.parentElement;
    at.append(host);
    const A = { color: new Set(['rgba(0, 0, 0, 0)']), len: new Set(['0px']), fs: new Set<string>(), fw: new Set<string>(), radius: new Set(['0px']) };
    const colorsIn = (s: string) => s.match(/rgba?\([^)]*\)|color\([^)]*\)/g) ?? [];
    for (const v of derived) { p.style.cssText = ''; p.style.paddingLeft = v; const l = getComputedStyle(p).paddingLeft; if (/^\d/.test(l)) A.len.add(l); }
    for (const n of tokens) {
      p.style.cssText = 'color: rgb(1, 2, 3)'; p.style.color = `var(${n})`; const c = getComputedStyle(p).color; if (c !== 'rgb(1, 2, 3)') A.color.add(c);
      p.style.cssText = ''; p.style.boxShadow = `var(${n})`; colorsIn(getComputedStyle(p).boxShadow).forEach((x) => A.color.add(x));
      p.style.cssText = ''; p.style.backgroundImage = `var(${n})`; colorsIn(getComputedStyle(p).backgroundImage).forEach((x) => A.color.add(x));
      p.style.cssText = ''; p.style.paddingLeft = `var(${n})`; const l = getComputedStyle(p).paddingLeft; if (/^\d/.test(l)) A.len.add(l);
      p.style.cssText = 'font-size: 3px'; p.style.fontSize = `var(${n})`; const f = getComputedStyle(p).fontSize; if (f !== '3px') A.fs.add(f);
      p.style.cssText = 'font-weight: 123'; p.style.fontWeight = `var(${n})`; const w = getComputedStyle(p).fontWeight; if (w !== '123') A.fw.add(w);
      p.style.cssText = ''; p.style.borderTopLeftRadius = `var(${n})`; const r = getComputedStyle(p).borderTopLeftRadius; if (r !== '0px') A.radius.add(r);
    }
    host.remove();
    allowedBy.set(key, A);
    return A;
  };
  const skip = (el: Element) => el.closest('[data-v3], .vh, [hidden], .btn.google svg, .qr-img');
  let n = 0;
  for (const el of Array.from(document.querySelectorAll('body *'))) {
    if (skip(el) || el.tagName === 'SCRIPT' || el.tagName === 'STYLE') continue;
    const cs = getComputedStyle(el);
    if (cs.display === 'none' || cs.visibility === 'hidden') continue;
    const r = el.getBoundingClientRect();
    if (!r.width && !r.height && !(el instanceof SVGElement)) continue;
    const A = allowed(el, cs);
    n++;
    const name = el.tagName.toLowerCase() + (el.id ? `#${el.id}` : '') + (typeof el.className === 'string' && el.className.trim() ? `.${el.className.trim().split(/\s+/).join('.')}` : '');
    const bad = (kind: string, prop: string, v: string) => out.push([kind, name, `${prop}: ${v}`]);
    const shape = el instanceof SVGElement && el.tagName.toLowerCase() !== 'svg';
    if (!shape) {
      if (!A.color.has(cs.color)) bad('colour', 'color', cs.color);
      if (!A.color.has(cs.backgroundColor)) bad('colour', 'background-color', cs.backgroundColor);
      for (const s of ['Top', 'Right', 'Bottom', 'Left'] as const) {
        if (parseFloat(cs[`border${s}Width`]) > 0 && cs[`border${s}Style`] !== 'none' && !A.color.has(cs[`border${s}Color`])) bad('colour', 'border-color', cs[`border${s}Color`]);
      }
      if (cs.outlineStyle !== 'none' && parseFloat(cs.outlineWidth) > 0 && !A.color.has(cs.outlineColor)) bad('colour', 'outline-color', cs.outlineColor);
      for (const c of cs.backgroundImage.match(/rgba?\([^)]*\)/g) ?? []) if (!A.color.has(c)) bad('colour', 'background-image', c);
      for (const c of cs.boxShadow.match(/rgba?\([^)]*\)/g) ?? []) if (!A.color.has(c)) bad('colour', 'box-shadow', c);
      if ([...el.childNodes].some((x) => x.nodeType === Node.TEXT_NODE && x.textContent?.trim())) {
        if (!A.fs.has(cs.fontSize)) bad('type', 'font-size', cs.fontSize);
        if (!A.fw.has(cs.fontWeight)) bad('type', 'font-weight', cs.fontWeight);
      }
      for (const s of ['Top', 'Right', 'Bottom', 'Left'] as const) if (!A.len.has(cs[`padding${s}`])) bad('spacing', `padding-${s.toLowerCase()}`, cs[`padding${s}`]);
      if (/flex|grid/.test(cs.display)) for (const g of ['rowGap', 'columnGap'] as const) if (cs[g] !== 'normal' && !A.len.has(cs[g])) bad('spacing', g, cs[g]);
      for (const c of ['TopLeft', 'TopRight', 'BottomRight', 'BottomLeft'] as const) {
        const v = cs[`border${c}Radius`];
        if (!v.split(' ').every((x) => A.radius.has(x))) bad('radius', 'border-radius', v);
      }
    } else {
      const tag = el.tagName.toLowerCase();
      for (const prop of ['fill', 'stroke'] as const) {
        if (!['path', 'circle', 'rect', 'ellipse', 'polygon', 'polyline', 'line', 'text'].includes(tag)) continue;
        if (prop === 'fill' && (tag === 'line' || tag === 'polyline')) continue;
        if (prop === 'stroke' && parseFloat(cs.strokeWidth) === 0) continue;
        const v = cs[prop];
        if (v === 'none' || v.startsWith('url(')) continue;
        if (!A.color.has(v)) bad('colour', prop, v);
      }
      if (tag === 'stop' && !A.color.has(cs.stopColor)) bad('colour', 'stop-color', cs.stopColor);
    }
  }
  return { n, out };
}, { tokens: TOKENS, derived: DERIVED });

async function load(page: Page, screen: Screen, width: number) {
  await page.setViewportSize({ width, height: width < 600 ? 844 : 900 });
  await page.goto(screen.url());
  await screen.ready(page);
  await page.evaluate(() => document.fonts.ready);
  await page.waitForTimeout(200);
}

for (const width of [1440, 390]) {
  for (const scheme of ['light', 'dark'] as const) {
    test(`${width}px ${scheme}: every v4 screen's computed values are the tokens'`, async ({ browser }) => {
      test.setTimeout(600_000);
      const context = await browser.newContext({ colorScheme: scheme, reducedMotion: 'reduce', locale: 'ko-KR' });
      await context.grantPermissions(['notifications']);
      // A page per state: one page through dozens of dev-server loads can run out of the browser's request resources
      // (net::ERR_INSUFFICIENT_RESOURCES on this LXC, master too) and stay blank.
      const fresh = async () => {
        const page = await context.newPage();
        page.setDefaultTimeout(20_000); // a state that does not open fails here, not at the test's end
        return page;
      };
      const found: string[] = [];
      let judged = 0;
      for (const screen of SCREENS) {
        for (const state of [null, ...(screen.open ?? []).filter((x) => width >= (x.from ?? 0))]) {
          const page = await fresh();
          if (screen.ring) await page.addInitScript((user) => { localStorage.setItem(`larmu.ring.on.${user}`, '1'); }, RING_USER);
          await load(page, screen, width);
          if (state) { await state.act(page); await page.waitForTimeout(200); }
          const res = await audit(page);
          judged += res.n;
          for (const [kind, element, value] of res.out as Found[]) found.push(`${screen.name}${state ? ` (${state.name})` : ''}: ${kind} ${element} ${value}`);
          await page.close();
        }
      }
      // The planted element: values no token resolves to (17px: not a space, a size or a type token), each caught — the four
      // paddings and corners one by one.
      const page = await fresh();
      await load(page, SCREENS[1], width);
      await page.evaluate(() => {
        const d = document.createElement('div');
        d.id = 'planted';
        d.textContent = 'x';
        d.style.cssText = 'padding:17px;color:rgb(1,2,3);font-size:15px;border-radius:5px';
        document.querySelector('#main')!.append(d);
      });
      const planted = (await audit(page)).out.filter(([, element]) => element.startsWith('div#planted'));
      expect(planted.map(([kind]) => kind).sort(), 'the planted element').toEqual(['colour', 'radius', 'radius', 'radius', 'radius', 'spacing', 'spacing', 'spacing', 'spacing', 'type']);
      await context.close();
      expect(judged).toBeGreaterThan(1000);
      const distinct = [...new Set(found)];
      expect(distinct, distinct.slice(0, 80).join('\n')).toEqual([]);
    });
  }
}
