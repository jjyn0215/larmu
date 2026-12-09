// LCP of the landing before and after (design/landing-v4): each base URL opened [runs] times in a fresh context with the CPU
// slowed 4× and a fast-3G-like network (CDP), the largest-contentful-paint entry read from the page. Local servers, so the
// numbers compare the two builds with each other, not with production.
//
//   node design/landing-v4/tools/lcp.mjs http://127.0.0.1:8767 http://127.0.0.1:8768 [runs]
import { createRequire } from 'node:module';

const require = createRequire(new URL('../../../web/node_modules/@playwright/test/package.json', import.meta.url));
const { chromium } = require('@playwright/test');
const [a, b, n = '5'] = process.argv.slice(2);
const browser = await chromium.launch({ channel: 'chrome', headless: true });
const median = (xs) => { const s = [...xs].sort((p, q) => p - q); return s[Math.floor(s.length / 2)]; };
for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
  for (const scheme of ['light', 'dark']) {
    const out = {};
    for (const base of [a, b]) {
      const runs = [];
      for (let i = 0; i < Number(n); i++) {
        const ctx = await browser.newContext({ viewport, colorScheme: scheme });
        const page = await ctx.newPage();
        const cdp = await ctx.newCDPSession(page);
        await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 });
        await cdp.send('Network.enable');
        await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 150, downloadThroughput: 200_000, uploadThroughput: 750e3 / 8 });
        await page.goto(base + '/', { waitUntil: 'load' });
        await page.waitForTimeout(500);
        const lcp = await page.evaluate(() => new Promise((res) => {
          new PerformanceObserver((list) => { const e = list.getEntries().at(-1); res({ t: Math.round(e.startTime), what: e.element?.tagName + (e.url ? ' ' + new URL(e.url).pathname.split('/').pop() : '') }); })
            .observe({ type: 'largest-contentful-paint', buffered: true });
        }));
        runs.push(lcp);
        await ctx.close();
      }
      out[base] = { median: median(runs.map((r) => r.t)), what: runs.at(-1).what, all: runs.map((r) => r.t) };
    }
    console.log(`${viewport.width} ${scheme}`, JSON.stringify(out));
  }
}
await browser.close();
