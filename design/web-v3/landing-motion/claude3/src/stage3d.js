// The 3D stage: one WebGL canvas under the chapter text, sticky for the whole story. Scroll position t runs 0..8, one unit
// per screen (hero, same time, choose, dismiss your own, offline, web, three steps, scenes, download). Every object's pose
// comes from keyframes in screen space, so the layout follows the viewport. Things that happen in the product (screens
// waking, buzzing, a switch, a dismissal, a selected row, a screen changing) are short timed animations that start when t
// crosses into their chapter; the movement between chapters is scrubbed by scroll.
import * as THREE from 'three';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';
import { makeMaterials, makePhone, makeWebPanel, PHONE } from './phone.js';
import ringUrl from './screens/ring.webp';
import ringPersonalUrl from './screens/ring-personal.webp';
import groupUrl from './screens/group.webp';
import togetherUrl from './screens/together.webp';
import membersUrl from './screens/members.webp';
import todayUrl from './screens/today.webp';
import schedKoUrl from './screens/sched-ko.webp';
import schedEnUrl from './screens/sched-en.webp';

const FOV = 28;
const TAN = Math.tan((FOV / 2) * Math.PI / 180);
const D2R = Math.PI / 180;
const LAST = 8;

// Keyframes per chapter t = 0..8. Phones: centre x/y and height h as fractions of the viewport, yaw/pitch/roll in degrees.
// W is the web window (w = width fraction). Off-screen poses sit below the frame.
const OUT = (x, h, yaw = 0) => ({ x, y: 1.5, h, yaw, pitch: 5, roll: 0 });
const LAYOUTS = {
  wide: {
    A: [
      { x: .5, y: .565, h: .74, yaw: -16, pitch: 6, roll: 0 },
      { x: .665, y: .55, h: .64, yaw: 0, pitch: 5, roll: 0 },
      { x: .665, y: .54, h: .74, yaw: -372, pitch: 6, roll: 0 },
      { x: .665, y: .55, h: .64, yaw: -360, pitch: 5, roll: 0 },
      { x: .675, y: .55, h: .78, yaw: -373, pitch: 6, roll: 0 },
      { x: .868, y: .585, h: .58, yaw: -378, pitch: 4, roll: 0 },
      { x: .665, y: .555, h: .56, yaw: -360, pitch: 4, roll: 0 },
      { x: .665, y: 1.5, h: .56, yaw: -360, pitch: 4, roll: 0 },
      { x: .78, y: .55, h: .78, yaw: -540, pitch: 9, roll: -5 },
    ],
    B: [
      { x: .5, y: .565, h: .6, yaw: -16, pitch: 6, roll: 0 },
      { x: .515, y: .565, h: .55, yaw: 24, pitch: 5, roll: -1.5 },
      OUT(.56, .55, 30),
      { x: .515, y: .565, h: .55, yaw: 24, pitch: 5, roll: -1.5 },
      OUT(.56, .55, 30), OUT(.56, .55, 20),
      { x: .50, y: .56, h: .52, yaw: 12, pitch: 4, roll: 0 },
      OUT(.50, .52, 12), OUT(.50, .52, 12),
    ],
    C: [
      { x: .5, y: .565, h: .6, yaw: -16, pitch: 6, roll: 0 },
      { x: .815, y: .565, h: .55, yaw: -24, pitch: 5, roll: 1.5 },
      OUT(.78, .55, -30),
      { x: .815, y: .565, h: .55, yaw: -24, pitch: 5, roll: 1.5 },
      OUT(.78, .55, -30), OUT(.78, .55, -20),
      { x: .83, y: .56, h: .52, yaw: -12, pitch: 4, roll: 0 },
      OUT(.83, .52, -12), OUT(.83, .52, -12),
    ],
    W: [0, 1, 2, 3, 4].map(() => ({ x: .6, y: 1.6, w: .46, yaw: 12, pitch: 3 }))
      .concat([{ x: .625, y: .52, w: .46, yaw: 12, pitch: 3 }], [6, 7, 8].map(() => ({ x: .45, y: 1.6, w: .46, yaw: 12, pitch: 3 }))),
  },
  narrow: {
    A: [
      { x: .5, y: .79, h: .50, yaw: -18, pitch: 7, roll: 0 },
      { x: .5, y: .655, h: .42, yaw: 0, pitch: 5, roll: 0 },
      { x: .5, y: .66, h: .50, yaw: -372, pitch: 6, roll: 0 },
      { x: .5, y: .655, h: .42, yaw: -360, pitch: 5, roll: 0 },
      { x: .5, y: .69, h: .50, yaw: -373, pitch: 6, roll: 0 },
      { x: .72, y: .775, h: .36, yaw: -378, pitch: 4, roll: 0 },
      { x: .5, y: .785, h: .27, yaw: -360, pitch: 4, roll: 0 },
      { x: .5, y: 1.5, h: .30, yaw: -360, pitch: 4, roll: 0 },
      { x: .5, y: 1.6, h: .40, yaw: -540, pitch: 9, roll: -5 },
    ],
    B: [
      { x: .5, y: .79, h: .42, yaw: -18, pitch: 7, roll: 0 },
      { x: .215, y: .67, h: .35, yaw: 22, pitch: 5, roll: -1.5 },
      OUT(.35, .33, 30),
      { x: .215, y: .67, h: .35, yaw: 22, pitch: 5, roll: -1.5 },
      OUT(.35, .33, 30), OUT(.35, .33, 20),
      { x: .18, y: .79, h: .245, yaw: 12, pitch: 4, roll: 0 },
      OUT(.18, .27, 12), OUT(.18, .27, 12),
    ],
    C: [
      { x: .5, y: .79, h: .42, yaw: -18, pitch: 7, roll: 0 },
      { x: .785, y: .67, h: .35, yaw: -22, pitch: 5, roll: 1.5 },
      OUT(.65, .33, -30),
      { x: .785, y: .67, h: .35, yaw: -22, pitch: 5, roll: 1.5 },
      OUT(.65, .33, -30), OUT(.65, .33, -20),
      { x: .82, y: .79, h: .245, yaw: -12, pitch: 4, roll: 0 },
      OUT(.82, .27, -12), OUT(.82, .27, -12),
    ],
    W: [0, 1, 2, 3, 4].map(() => ({ x: .5, y: 1.7, w: .92, yaw: 0, pitch: 6 }))
      .concat([{ x: .5, y: .545, w: .92, yaw: 0, pitch: 6 }], [6, 7, 8].map(() => ({ x: .5, y: 1.7, w: .92, yaw: 0, pitch: 6 }))),
  },
};

const clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v));
const smooth = (a, b, v) => { const x = clamp((v - a) / (b - a)); return x * x * (3 - 2 * x); };
const easeInOut = (x) => (x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2);
const lerp = (a, b, k) => a + (b - a) * k;

// When, inside a chapter-to-chapter scroll, each object moves (start and length as fractions of that screen of scroll):
// B and C fan out only once the hero text has gone; the web window leaves before the steps come up.
const TIMING = { B: { 0: [0.4, 0.5] }, C: { 0: [0.4, 0.5] }, W: { 5: [0.02, 0.4] } };
function poseAt(frames, t, who) {
  const k = clamp(Math.floor(t), 0, frames.length - 2);
  const [from, span] = TIMING[who]?.[k] || [0.12, 0.76];
  const e = easeInOut(clamp((t - k - from) / span));
  const a = frames[k], b = frames[k + 1], out = {};
  for (const key of Object.keys(a)) out[key] = lerp(a[key], b[key], e);
  return { pose: out, seg: k, e };
}

// The captures' switch: 04-group's "07:00 기상" switch (on) and the same screen's off switch, in capture pixels.
const SWITCH_ON = { x: 536, y: 637, w: 112, h: 72 };
const SWITCH_OFF = { x: 532, y: 1030, w: 112, h: 72 };
// The web schedule's 07:00 row in the 1280 x 568 capture.
const ROW = { x: 60, y: 342, w: 1160, h: 82 };

/** A short timed animation toward a target (0 or 1): scroll only starts product events, they play at their own speed. */
class Toggle {
  constructor(ms) { this.ms = ms; this.v = 0; this.target = 0; }
  set(target) { this.target = target; }
  step(dt) {
    if (this.v === this.target) return false;
    const d = dt / this.ms;
    this.v = this.target > this.v ? Math.min(this.target, this.v + d) : Math.max(this.target, this.v - d);
    return true;
  }
  snap() { this.v = this.target; }
}

export async function createStage({ canvas, story, lang, poster = null, onReady }) {
  const narrowMQ = matchMedia('(max-aspect-ratio: 11/10)');
  const fineMQ = matchMedia('(hover: hover) and (pointer: fine)');
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, alpha: true, powerPreference: 'high-performance', preserveDrawingBuffer: !!poster });
  renderer.setClearColor(0x000000, 0);
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;

  const scene = new THREE.Scene();
  const pmrem = new THREE.PMREMGenerator(renderer);
  const env = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
  scene.environment = env;
  const key = new THREE.DirectionalLight(0xffffff, 1.4);
  key.position.set(-300, 500, 400);
  scene.add(key);
  // A cool rim from behind on the right: draws the frame's edge and chamfer against a dark sky.
  const rim = new THREE.DirectionalLight(0xdfe6ff, 1.1);
  rim.position.set(500, 260, -420);
  scene.add(rim);
  // Near plane far from the eye: the screen sits 0.15mm over the glass, which needs the depth precision.
  const camera = new THREE.PerspectiveCamera(FOV, 1, 150, 9000);

  const loader = new THREE.TextureLoader();
  const load = (url) => new Promise((resolve, reject) => loader.load(url, (tex) => {
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.anisotropy = Math.min(8, renderer.capabilities.getMaxAnisotropy());
    resolve(tex);
  }, undefined, reject));
  const [ringTex, ringPersonalTex, groupImg, togetherTex, membersTex, todayTex, schedKo, schedEn] =
    await Promise.all([ringUrl, ringPersonalUrl, groupUrl, togetherUrl, membersUrl, todayUrl, schedKoUrl, schedEnUrl].map(load));

  function canvasTexture(w, h) {
    const c = document.createElement('canvas');
    c.width = w; c.height = h;
    const tex = new THREE.CanvasTexture(c);
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.anisotropy = ringTex.anisotropy;
    return { tex, ctx: c.getContext('2d') };
  }
  // The group screen, whose "07:00 기상" switch can be off: the same screen's own off switch is drawn over it.
  const group = canvasTexture(720, 1600);
  function paintGroup(on) {
    group.ctx.globalAlpha = 1;
    group.ctx.drawImage(groupImg.image, 0, 0);
    group.ctx.globalAlpha = 1 - on;
    group.ctx.drawImage(groupImg.image, SWITCH_OFF.x, SWITCH_OFF.y, SWITCH_OFF.w, SWITCH_OFF.h, SWITCH_ON.x, SWITCH_ON.y, SWITCH_ON.w, SWITCH_ON.h);
    group.ctx.globalAlpha = 1;
    group.tex.needsUpdate = true;
  }
  // The web schedule, whose 07:00 row can be selected (the web's light peach under the ink and a start edge).
  const web = canvasTexture(1280, 568);
  let webLang = lang;
  function paintWeb(sel) {
    const c = web.ctx;
    c.globalCompositeOperation = 'source-over';
    c.drawImage((webLang === 'en' ? schedEn : schedKo).image, 0, 0);
    if (sel > 0) {
      c.globalCompositeOperation = 'multiply';
      c.globalAlpha = sel;
      c.fillStyle = '#FFE9D9';
      c.fillRect(ROW.x, ROW.y, ROW.w, ROW.h);
      c.globalCompositeOperation = 'source-over';
      c.fillStyle = '#925030';
      c.fillRect(ROW.x, ROW.y + 6, 5, ROW.h - 12);
      c.globalAlpha = 1;
    }
    web.tex.needsUpdate = true;
  }
  const TEX = { ring: ringTex, personal: ringPersonalTex, group: group.tex, together: togetherTex, members: membersTex, today: todayTex };

  const mats = makeMaterials(env);
  const phones = { A: makePhone(mats), B: makePhone(mats), C: makePhone(mats) };
  for (const p of Object.values(phones)) scene.add(p.group);
  const panel = makeWebPanel(mats, 1280 / 568);
  panel.screen.material.map = web.tex;
  scene.add(panel.group);

  // Which capture each phone shows at scroll t. A swaps behind its back while it turns for "choose".
  function screenFor(k, t, dismissed) {
    if (k === 'A') {
      if (dismissed && t >= 2.92 && t < 3.5) return 'today'; // dismissed: back to Today, the next alarm on top
      if (t < 1) return 'ring';
      if (t < 2) return poseAt(layout.A, t, 'A').e >= 0.5 ? 'group' : 'ring';
      if (t < 2.5) return 'group';
      if (t < 4.5) return 'ring';
      if (t < 5.5) return 'personal'; // the web chapter: the same 07:00 alarm as the selected row
      return 'members';
    }
    if (t < 5) return 'ring';
    return k === 'B' ? 'together' : 'group';
  }
  // A screen change: the new capture fades in over the old one (180ms), then becomes the base.
  const screens = {};
  for (const k of ['A', 'B', 'C']) screens[k] = { base: null, next: null, fade: new Toggle(180) };
  function updateScreen(k, t, instant, dismissed) {
    const s = screens[k], p = phones[k], want = screenFor(k, t, dismissed);
    const swapBehind = k === 'A' && t >= 1 && t < 2; // the turn hides the change
    if (s.base === null || instant || swapBehind) {
      if (s.base !== want) { s.base = want; s.next = null; s.fade.v = 0; s.fade.target = 0; }
    } else if (want !== s.base && want !== s.next) {
      s.next = want; s.fade.v = 0; s.fade.target = 1;
    } else if (want === s.base && s.next) {
      s.next = null; s.fade.v = 0; s.fade.target = 0;
    }
    if (s.next && s.fade.v >= 1) { s.base = s.next; s.next = null; s.fade.v = 0; s.fade.target = 0; }
    p.screen.material.map = TEX[s.base];
    p.top.material.map = TEX[s.next || s.base];
    p.top.material.opacity = s.next ? s.fade.v : 0;
  }

  // Product events.
  const wake = { A: new Toggle(160), B: new Toggle(160), C: new Toggle(160) };
  const sw = new Toggle(260);
  const row = new Toggle(220);
  // "Dismiss your own": once the chapter has settled, A is dismissed 1.1s later: it stops buzzing and goes back to Today;
  // B and C keep ringing.
  let dismissSince = null;

  let W = 1, H = 1, layout = LAYOUTS.wide, t = 0, last = 0, clock = 0, raf = 0, visible = true, dirty = true;
  let pointer = { x: 0, y: 0 };
  const tilt = { x: 0, y: 0 };
  let paintedSwitch = -1, paintedRow = -1;
  const frames = []; // main-thread ms per drawn frame (update + render call), for the README's measurement

  function resize() {
    const r = canvas.getBoundingClientRect();
    W = Math.max(1, r.width); H = Math.max(1, r.height);
    const cap = poster ? 2.5 : narrowMQ.matches ? 1.75 : 2;
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, cap));
    renderer.setSize(W, H, false);
    camera.aspect = W / H;
    camera.updateProjectionMatrix();
    layout = narrowMQ.matches ? LAYOUTS.narrow : LAYOUTS.wide;
    dirty = true;
  }

  function place(obj, p, size, isPhone) {
    const depth = isPhone ? size / (p.h * 2 * TAN) : size / (p.w * 2 * TAN * camera.aspect);
    obj.position.set((p.x - 0.5) * 2 * depth * TAN * camera.aspect, (0.5 - p.y) * 2 * depth * TAN, -depth);
    obj.rotation.set(p.pitch * D2R, p.yaw * D2R, (p.roll || 0) * D2R, 'YXZ');
  }

  // Ringing phones buzz: two 350ms pulses every 1.6s, all in step.
  function buzzAmp(ms) {
    const ph = (ms % 1600) / 1600;
    const pulse = (a, b) => smooth(a, a + 0.03, ph) * (1 - smooth(b - 0.03, b, ph));
    return Math.max(pulse(0.0, 0.22), pulse(0.31, 0.53));
  }

  function update(dt) {
    const inDismiss = t >= 2.92 && t < 3.9;
    if (inDismiss) { if (dismissSince === null) dismissSince = clock; } else dismissSince = null;
    const dismissed = poster ? inDismiss : inDismiss && clock - dismissSince > 1100;

    wake.A.set(t < 0.25 || (t >= 0.9 && !(t >= 3.5 && t < 3.9)) ? 1 : 0);
    wake.B.set(t >= 0.9 ? 1 : 0);
    wake.C.set(t >= 0.9 ? 1 : 0);
    sw.set((t >= 1.88 && t < 2.5) || t >= 5.9 ? 1 : 0);
    row.set(t >= 4.88 && t < 5.5 ? 1 : 0);

    let moving = false;
    for (const k of ['A', 'B', 'C']) { moving = wake[k].step(dt) || moving; moving = screens[k].fade.step(dt) || moving; }
    moving = sw.step(dt) || moving;
    moving = row.step(dt) || moving;
    if (poster) { for (const k of ['A', 'B', 'C']) { wake[k].snap(); screens[k].fade.snap(); } sw.snap(); row.snap(); }
    if (sw.v !== paintedSwitch) { paintGroup(sw.v); paintedSwitch = sw.v; }
    if (row.v !== paintedRow) { paintWeb(row.v); paintedRow = row.v; }

    const heroW = 1 - smooth(0, 0.3, t);
    tilt.x += (pointer.x - tilt.x) * 0.08;
    tilt.y += (pointer.y - tilt.y) * 0.08;
    const tilting = Math.abs(pointer.x - tilt.x) + Math.abs(pointer.y - tilt.y) > 0.001;

    const ringing = (k) => {
      if (poster) return false;
      if (k === 'A') return t < 0.25 || (t >= 0.9 && t < 1.5) || (t >= 2.5 && t < 3.5 && !dismissed) || (t >= 3.9 && t < 4.5);
      return (t >= 0.9 && t < 1.5) || (t >= 2.5 && t < 3.5);
    };
    const amp0 = buzzAmp(clock);
    const shake = Math.sin(clock * 2 * Math.PI * 0.03);
    let buzzing = false;

    for (const k of ['A', 'B', 'C']) {
      const p = phones[k];
      const { pose } = poseAt(layout[k], t, k);
      if (k === 'A') { pose.yaw += tilt.x * 6 * heroW; pose.pitch += tilt.y * 4 * heroW; }
      place(p.group, pose, PHONE.h, true);
      const amp = ringing(k) ? amp0 * (k === 'A' && t < 0.25 ? 0.6 : 1) : 0;
      buzzing = buzzing || ringing(k);
      p.inner.position.x = amp * shake * 0.45;
      p.inner.rotation.z = amp * shake * 0.6 * D2R;
      updateScreen(k, t, !!poster, dismissed);
      const lit = wake[k].v;
      p.screen.material.color.setScalar(lit);
      p.top.material.color.setScalar(lit);
      // B and C exist only while they are part of a chapter (in the hero they would only sit behind A).
      if (k !== 'A') p.group.visible = t > 0.02 && pose.y < 1.3;
      else p.group.visible = pose.y < 1.4;
    }
    const wp = poseAt(layout.W, t, 'W').pose;
    place(panel.group, wp, panel.size.w, false);
    panel.group.visible = wp.y < 1.45;
    return moving || tilting || buzzing || (dismissSince !== null && clock - dismissSince < 1300);
  }

  function render() { renderer.render(scene, camera); }

  function progress() {
    const r = story.getBoundingClientRect();
    return clamp(-r.top / (window.innerHeight || 1), 0, LAST);
  }

  function boundsOf(objs) {
    const box = new THREE.Box3();
    for (const o of objs) box.expandByObject(o);
    const pts = [];
    for (const x of [box.min.x, box.max.x]) for (const y of [box.min.y, box.max.y]) for (const z of [box.min.z, box.max.z]) pts.push(new THREE.Vector3(x, y, z).project(camera));
    const xs = pts.map((p) => (p.x + 1) / 2), ys = pts.map((p) => (1 - p.y) / 2);
    return { x: Math.min(...xs), y: Math.min(...ys), w: Math.max(...xs) - Math.min(...xs), h: Math.max(...ys) - Math.min(...ys) };
  }

  if (poster) {
    // Capture mode: one still frame at a chapter's resting state.
    t = poster.t;
    resize();
    update(0);
    render();
    const rect = boundsOf(poster.objects.map((k) => (k === 'W' ? panel.group : phones[k].group)));
    return { rect, canvas };
  }

  function frame(now) {
    raf = 0;
    // Real elapsed time (capped for tab switches), so a switch takes 260ms even when frames are slow.
    const dt = last ? Math.min(now - last, 250) : 16;
    last = now;
    clock += dt;
    const nt = progress();
    if (nt !== t) { t = nt; dirty = true; }
    const c0 = performance.now();
    const active = update(dt);
    if (dirty || active) {
      render();
      dirty = false;
      frames.push(performance.now() - c0);
      if (frames.length > 600) frames.shift();
    }
    if (active) schedule(); else last = 0;
  }
  function schedule() { if (!raf && visible && !document.hidden) raf = requestAnimationFrame(frame); }
  const wakeUp = () => { dirty = true; schedule(); };

  resize();
  t = progress();
  update(0);
  for (const k of ['A', 'B', 'C']) { wake[k].snap(); screens[k].fade.snap(); }
  sw.snap(); row.snap();
  update(0);
  render();
  onReady?.();

  new ResizeObserver(() => { resize(); wakeUp(); }).observe(canvas);
  narrowMQ.addEventListener('change', () => { resize(); wakeUp(); });
  window.addEventListener('scroll', wakeUp, { passive: true });
  document.addEventListener('visibilitychange', () => { last = 0; if (!document.hidden) wakeUp(); });
  new IntersectionObserver(([en]) => { visible = en.isIntersecting; if (visible) wakeUp(); }).observe(story);
  window.addEventListener('pointermove', (e) => {
    if (!fineMQ.matches || e.pointerType !== 'mouse') return;
    pointer = { x: e.clientX / window.innerWidth * 2 - 1, y: e.clientY / window.innerHeight * 2 - 1 };
    wakeUp();
  }, { passive: true });
  schedule();

  return {
    setLang(l) { webLang = l; paintWeb(row.v); wakeUp(); },
    stats: () => ({ calls: renderer.info.render.calls, triangles: renderer.info.render.triangles, pixelRatio: renderer.getPixelRatio(),
      size: [renderer.domElement.width, renderer.domElement.height], frames: frames.slice() }),
  };
}
