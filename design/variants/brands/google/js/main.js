/* 부팅 · 해시 파라미터 · 1초 틱(상태 바 시계, 남은 시간, 스누즈 재울림) */
'use strict';

function readHash() {
  const p = new URLSearchParams(location.hash.slice(1));
  return Object.fromEntries(p.entries());
}

function boot() {
  Store.load();
  const q = readHash();
  if (q.reset === 'demo' || q.reset === 'first') Store.reset(q.reset);
  if (q.theme === 'dark' || q.theme === 'light') ui.theme = q.theme;
  if (q.seed && Color.SEEDS[q.seed]) ui.seed = q.seed;
  if (q.rm) ui.rm = q.rm === '1';
  if (q.offline) Store.state.online = q.offline !== '1';
  if (q.view === 'web' || q.view === 'app') ui.view = q.view;
  Store.state.ring = null; // 새로 고침 시 울림 화면은 복원하지 않음
  if (Store.state.route.name === 'edit') Store.state.route = { name: 'today' };
  saveUi();
  Motion.install();
  applyTheme();
  syncReduced();
  rmQuery.addEventListener('change', syncReduced);
  buildViewer();
  buildPhone();
  setView(ui.view);
  renderScreen();
  syncStatus();
  requestAnimationFrame(fitPhone);
  if (q.screen) { const j = JUMPS.find((x) => x.id === q.screen); if (j) setTimeout(j.go, 80); }
  setInterval(tick, 1000);
}

function tick() {
  const s = S();
  syncStatus();
  const hr = $('#heroRemain');
  if (hr && hr.dataset.t) { const t = Number(hr.dataset.t); hr.textContent = `${fmt.dayHeader(t)} · ${fmt.remain(t - Date.now())}`; }
  if (!s.ring) {
    for (const [id, v] of Object.entries(s.snooze)) {
      if (v.until <= Date.now()) { startRing(id, { fromSnooze: true }); break; }
    }
  }
}

document.addEventListener('DOMContentLoaded', boot);
