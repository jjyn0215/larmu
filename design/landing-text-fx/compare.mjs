// The landing before and after the hero text (design/landing-text-fx): LCP and CLS of two static servers over built dists, CPU
// 4× slower and a slow network, 5 runs each, at 1440 and 390 in light and dark.
//
//   node design/landing-text-fx/compare.mjs http://127.0.0.1:8771 http://127.0.0.1:8772
import { createRequire } from 'node:module';

const require = createRequire(new URL('../../web/node_modules/@playwright/test/package.json', import.meta.url));
const { chromium } = require('@playwright/test');
const [before, after] = process.argv.slice(2);
const browser = await chromium.launch({ channel: 'chrome', headless: true });
const median = (xs) => [...xs].sort((a, b) => a - b)[Math.floor(xs.length / 2)];
for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) for (const scheme of ['light', 'dark']) for (const path of ['/', '/ja/']) {
  const row = [];
  for (const base of [before, after]) {
    const lcps = [], clss = [];
    for (let i = 0; i < 5; i++) {
      const ctx = await browser.newContext({ viewport, colorScheme: scheme });
      const page = await ctx.newPage();
      const cdp = await ctx.newCDPSession(page);
      await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 });
      await cdp.send('Network.enable');
      await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 150, downloadThroughput: 200_000, uploadThroughput: 93_750 });
      await page.goto(base + path, { waitUntil: 'load' });
      await page.waitForTimeout(4500);
      const r = await page.evaluate(() => new Promise((done) => {
        let lcp = 0, cls = 0;
        new PerformanceObserver((l) => { lcp = Math.round(l.getEntries().at(-1).startTime); }).observe({ type: 'largest-contentful-paint', buffered: true });
        new PerformanceObserver((l) => { for (const e of l.getEntries()) if (!e.hadRecentInput) cls += e.value; }).observe({ type: 'layout-shift', buffered: true });
        setTimeout(() => done({ lcp, cls }), 100);
      }));
      lcps.push(r.lcp); clss.push(r.cls);
      await ctx.close();
    }
    row.push(`LCP ${median(lcps)} CLS ${Math.max(...clss).toFixed(4)}`);
  }
  console.log(`${viewport.width} ${scheme} ${path.padEnd(4)} before ${row[0]} | after ${row[1]}`);
}
await browser.close();
