// LCP and CLS of the landing per text effect (a VITE_LANDING_FX=1 build), CPU 4× slower and a slow network, 5 runs each.
import { createRequire } from 'node:module';
const require = createRequire(new URL('../../web/node_modules/@playwright/test/package.json', import.meta.url));
const { chromium } = require('@playwright/test');
const BASE = process.argv[2];
const browser = await chromium.launch({ channel: 'chrome', headless: true });
const median = (xs) => [...xs].sort((a, b) => a - b)[Math.floor(xs.length / 2)];
for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) for (const path of ['/', '/?fx=', '/?fx=lines', '/?fx=roll', '/?fx=lines,roll', '/?fx=fill', '/?fx=ink,grad,glow', '/?fx=all', '/ja/?fx=all']) {
  const lcps = [], clss = []; let what = '';
  for (let i = 0; i < 5; i++) {
    const ctx = await browser.newContext({ viewport, colorScheme: 'light' });
    const page = await ctx.newPage();
    const cdp = await ctx.newCDPSession(page);
    await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 });
    await cdp.send('Network.enable');
    await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 150, downloadThroughput: 200_000, uploadThroughput: 93_750 });
    await page.goto(BASE + path, { waitUntil: 'load' });
    await page.waitForTimeout(4500);
    const r = await page.evaluate(() => new Promise((done) => {
      let lcp = null, cls = 0;
      new PerformanceObserver((l) => { const e = l.getEntries().at(-1); lcp = { t: Math.round(e.startTime), what: e.element ? e.element.tagName + (e.element.id ? '#' + e.element.id : '') : '' }; }).observe({ type: 'largest-contentful-paint', buffered: true });
      new PerformanceObserver((l) => { for (const e of l.getEntries()) if (!e.hadRecentInput) cls += e.value; }).observe({ type: 'layout-shift', buffered: true });
      setTimeout(() => done({ lcp, cls }), 100);
    }));
    lcps.push(r.lcp.t); clss.push(r.cls); what = r.lcp.what;
    await ctx.close();
  }
  console.log(`${viewport.width} ${path.padEnd(18)} LCP ${median(lcps)} (${lcps.join(',')}) ${what}  CLS max ${Math.max(...clss).toFixed(4)}`);
}
await browser.close();
