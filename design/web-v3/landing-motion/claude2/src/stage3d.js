// The 3D stage: one WebGL canvas behind the chapter text, sticky for the whole story. Scroll position t runs 0..4
// (hero, same time, choose, web, get the app); every object's pose comes from keyframes given in screen space, so the layout follows the
// viewport. Things that happen in the product (screens waking, the phones buzzing, a switch turning on, a row being
// selected) are short timed animations that start when t crosses their chapter; everything else is scrubbed by scroll.
import * as THREE from 'three';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';
import { makeMaterials, makePhone, makeWebPanel, PHONE } from './phone.js';
import ringUrl from './screens/ring.webp';
import groupUrl from './screens/group.webp';
import schedKoUrl from './screens/sched-ko.webp';
import schedEnUrl from './screens/sched-en.webp';

const FOV = 28;
const TAN = Math.tan((FOV / 2) * Math.PI / 180);
const D2R = Math.PI / 180;

// Keyframes per chapter (t = 0..4). Phones: centre x/y and height h as fractions of the viewport, yaw/pitch/roll in
// degrees. B and C wait hidden behind A in the hero, fan out for "same time", and leave downwards for "choose".
const LAYOUTS = {
  wide: {
    A: [
      { x: .5, y: .565, h: .74, yaw: -16, pitch: 6, roll: 0 },
      { x: .665, y: .55, h: .64, yaw: 0, pitch: 5, roll: 0 },
      { x: .665, y: .54, h: .74, yaw: -372, pitch: 6, roll: 0 },
      { x: .868, y: .585, h: .58, yaw: -378, pitch: 4, roll: 0 },
      { x: .78, y: .55, h: .78, yaw: -540, pitch: 9, roll: -5 },
    ],
    B: [
      { x: .5, y: .565, h: .6, yaw: -16, pitch: 6, roll: 0 },
      { x: .515, y: .565, h: .55, yaw: 24, pitch: 5, roll: -1.5 },
      { x: .56, y: 1.45, h: .55, yaw: 30, pitch: 5, roll: -4 },
      { x: .56, y: 1.45, h: .55, yaw: 30, pitch: 5, roll: -4 },
      { x: .56, y: 1.45, h: .55, yaw: 30, pitch: 5, roll: -4 },
    ],
    C: [
      { x: .5, y: .565, h: .6, yaw: -16, pitch: 6, roll: 0 },
      { x: .815, y: .565, h: .55, yaw: -24, pitch: 5, roll: 1.5 },
      { x: .78, y: 1.45, h: .55, yaw: -30, pitch: 5, roll: 4 },
      { x: .78, y: 1.45, h: .55, yaw: -30, pitch: 5, roll: 4 },
      { x: .78, y: 1.45, h: .55, yaw: -30, pitch: 5, roll: 4 },
    ],
    W: [
      { x: .58, y: 1.6, w: .50, yaw: 12, pitch: 3 },
      { x: .58, y: 1.6, w: .50, yaw: 12, pitch: 3 },
      { x: .58, y: 1.6, w: .50, yaw: 12, pitch: 3 },
      { x: .625, y: .52, w: .46, yaw: 12, pitch: 3 },
      { x: .40, y: 1.6, w: .46, yaw: 12, pitch: 3 },
    ],
  },
  narrow: {
    A: [
      { x: .5, y: .79, h: .50, yaw: -18, pitch: 7, roll: 0 },
      { x: .5, y: .655, h: .42, yaw: 0, pitch: 5, roll: 0 },
      { x: .5, y: .66, h: .50, yaw: -372, pitch: 6, roll: 0 },
      { x: .72, y: .775, h: .36, yaw: -378, pitch: 4, roll: 0 },
      { x: .66, y: .74, h: .48, yaw: -540, pitch: 9, roll: -5 },
    ],
    B: [
      { x: .5, y: .79, h: .42, yaw: -18, pitch: 7, roll: 0 },
      { x: .215, y: .67, h: .35, yaw: 22, pitch: 5, roll: -1.5 },
      { x: .35, y: 1.5, h: .33, yaw: 30, pitch: 5, roll: -4 },
      { x: .35, y: 1.5, h: .33, yaw: 30, pitch: 5, roll: -4 },
      { x: .35, y: 1.5, h: .33, yaw: 30, pitch: 5, roll: -4 },
    ],
    C: [
      { x: .5, y: .79, h: .42, yaw: -18, pitch: 7, roll: 0 },
      { x: .785, y: .67, h: .35, yaw: -22, pitch: 5, roll: 1.5 },
      { x: .65, y: 1.5, h: .33, yaw: -30, pitch: 5, roll: 4 },
      { x: .65, y: 1.5, h: .33, yaw: -30, pitch: 5, roll: 4 },
      { x: .65, y: 1.5, h: .33, yaw: -30, pitch: 5, roll: 4 },
    ],
    W: [
      { x: .5, y: 1.7, w: .92, yaw: 0, pitch: 6 },
      { x: .5, y: 1.7, w: .92, yaw: 0, pitch: 6 },
      { x: .5, y: 1.7, w: .92, yaw: 0, pitch: 6 },
      { x: .5, y: .545, w: .92, yaw: 0, pitch: 6 },
      { x: .5, y: 1.7, w: .92, yaw: 0, pitch: 6 },
    ],
  },
};

const clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v));
const smooth = (a, b, v) => { const x = clamp((v - a) / (b - a)); return x * x * (3 - 2 * x); };
const easeInOut = (x) => (x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2);
const lerp = (a, b, k) => a + (b - a) * k;

/** Pose of one object at scroll t: hold around each chapter, move between them. */
// When, inside a chapter-to-chapter scroll, each object moves: B and C fan out only once the hero text has gone; the web
// window leaves before the dark block and its title come up.
const TIMING = { B: { 0: [0.4, 0.5] }, C: { 0: [0.4, 0.5] }, W: { 3: [0.02, 0.4] } };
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

/** A short timed animation toward a target (0 or 1), so product events play at their own speed while scroll only triggers them. */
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
  renderer.toneMappingExposure = 1.0;

  const scene = new THREE.Scene();
  const pmrem = new THREE.PMREMGenerator(renderer);
  const env = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
  scene.environment = env;
  const key = new THREE.DirectionalLight(0xffffff, 1.4);
  key.position.set(-300, 500, 400);
  scene.add(key);

  // Near plane far from the eye: the screen sits 0.15mm over the glass, which needs the depth precision.
  const camera = new THREE.PerspectiveCamera(FOV, 1, 150, 9000);

  const loader = new THREE.TextureLoader();
  const load = (url) => new Promise((resolve, reject) => loader.load(url, (t) => {
    t.colorSpace = THREE.SRGBColorSpace;
    t.anisotropy = Math.min(8, renderer.capabilities.getMaxAnisotropy());
    resolve(t);
  }, undefined, reject));
  const [ringTex, groupImgTex, schedKo, schedEn] = await Promise.all([load(ringUrl), load(groupUrl), load(schedKoUrl), load(schedEnUrl)]);

  // Canvas textures for the two screens that change: the group screen's switch and the web schedule's selected row.
  const groupCanvas = document.createElement('canvas');
  groupCanvas.width = 720; groupCanvas.height = 1600;
  const gctx = groupCanvas.getContext('2d');
  const groupTex = new THREE.CanvasTexture(groupCanvas);
  groupTex.colorSpace = THREE.SRGBColorSpace;
  groupTex.anisotropy = ringTex.anisotropy;
  function paintGroup(on) {
    gctx.globalAlpha = 1;
    gctx.drawImage(groupImgTex.image, 0, 0);
    // Off: the same screen's own off switch drawn over the on one, fading out as it turns on.
    gctx.globalAlpha = 1 - on;
    gctx.drawImage(groupImgTex.image, SWITCH_OFF.x, SWITCH_OFF.y, SWITCH_OFF.w, SWITCH_OFF.h, SWITCH_ON.x, SWITCH_ON.y, SWITCH_ON.w, SWITCH_ON.h);
    gctx.globalAlpha = 1;
    groupTex.needsUpdate = true;
  }

  const webCanvas = document.createElement('canvas');
  webCanvas.width = 1280; webCanvas.height = 568;
  const wctx = webCanvas.getContext('2d');
  const webTex = new THREE.CanvasTexture(webCanvas);
  webTex.colorSpace = THREE.SRGBColorSpace;
  webTex.anisotropy = ringTex.anisotropy;
  let webLang = lang;
  function paintWeb(sel) {
    wctx.globalCompositeOperation = 'source-over';
    wctx.drawImage((webLang === 'en' ? schedEn : schedKo).image, 0, 0);
    if (sel > 0) {
      // The admin's selected row: the web's light peach (#FFF1E6) under the ink, and a 3px start edge.
      wctx.globalCompositeOperation = 'multiply';
      wctx.globalAlpha = sel;
      wctx.fillStyle = '#FFE9D9';
      wctx.fillRect(ROW.x, ROW.y, ROW.w, ROW.h);
      wctx.globalCompositeOperation = 'source-over';
      wctx.fillStyle = '#925030';
      wctx.fillRect(ROW.x, ROW.y + 6, 5, ROW.h - 12);
      wctx.globalAlpha = 1;
    }
    webTex.needsUpdate = true;
  }

  const mats = makeMaterials(env);
  const phones = { A: makePhone(mats), B: makePhone(mats), C: makePhone(mats) };
  for (const p of Object.values(phones)) { p.screen.material.map = ringTex; p.top.material.map = ringTex; scene.add(p.group); }
  const web = makeWebPanel(mats, 1280 / 568);
  web.screen.material.map = webTex;
  scene.add(web.group);

  // Timed product events.
  const wake = { A: new Toggle(160), B: new Toggle(160), C: new Toggle(160) };
  const sw = new Toggle(260);
  const row = new Toggle(220);
  const ringBack = new Toggle(180); // for "web": A's screen changes back to the ring screen
  let paintedSwitch = -1, paintedRow = -1;

  let W = 1, H = 1, layout = LAYOUTS.wide, t = 0, last = 0, clock = 0, raf = 0, visible = true, dirty = true;
  let pointer = { x: 0, y: 0 }, tilt = { x: 0, y: 0 };
  const frames = []; // main-thread ms per drawn frame (update + render call), for the measurement in the README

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

  function targets() {
    const ringing = t >= 0.9;
    wake.A.set(t < 0.25 || ringing ? 1 : 0);
    wake.B.set(ringing ? 1 : 0);
    wake.C.set(ringing ? 1 : 0);
    sw.set(t >= 1.88 ? 1 : 0);
    row.set(t >= 2.88 ? 1 : 0);
    ringBack.set(t >= 2.45 ? 1 : 0);
  }

  function update(dt) {
    targets();
    let moving = false;
    for (const k of ['A', 'B', 'C']) moving = wake[k].step(dt) || moving;
    moving = sw.step(dt) || moving;
    moving = row.step(dt) || moving;
    moving = ringBack.step(dt) || moving;
    if (poster) { for (const k of ['A', 'B', 'C']) wake[k].snap(); sw.snap(); row.snap(); ringBack.snap(); }

    if (sw.v !== paintedSwitch) { paintGroup(sw.v); paintedSwitch = sw.v; }
    if (row.v !== paintedRow) { paintWeb(row.v); paintedRow = row.v; }

    const heroW = 1 - smooth(0, 0.3, t);
    tilt.x += (pointer.x - tilt.x) * 0.08;
    tilt.y += (pointer.y - tilt.y) * 0.08;
    const tilting = Math.abs(pointer.x - tilt.x) + Math.abs(pointer.y - tilt.y) > 0.001;

    const buzzOn = !poster && (t < 0.25 || (t >= 0.9 && t < 1.5));
    const amp = buzzOn ? buzzAmp(clock) * (t < 0.25 ? 0.6 : 1) : 0;
    const shake = Math.sin(clock * 2 * Math.PI * 0.03);

    for (const k of ['A', 'B', 'C']) {
      const p = phones[k];
      const { pose, seg, e } = poseAt(layout[k], t, k);
      if (k === 'A') { pose.yaw += tilt.x * 6 * heroW; pose.pitch += tilt.y * 4 * heroW; }
      place(p.group, pose, PHONE.h, true);
      p.inner.position.x = amp * shake * 0.45;
      p.inner.rotation.z = amp * shake * 0.6 * D2R;
      const lit = wake[k].v;
      p.screen.material.color.setScalar(lit);
      p.top.material.color.setScalar(lit);
      // B and C exist only from the first move on (in the hero they would only sit behind A).
      if (k !== 'A') p.group.visible = t > 0.02 && !(seg >= 2);
      if (k === 'A') {
        // A turns once for "choose": the capture changes while its back faces the camera.
        const spinPast = seg > 1 || (seg === 1 && e >= 0.5);
        p.screen.material.map = spinPast ? groupTex : ringTex;
        // For "web", the ring screen comes back over the group screen (a quick switch, not scrubbed).
        p.top.material.opacity = ringBack.v;
      } else {
        p.top.material.opacity = 0;
      }
    }
    const wp = poseAt(layout.W, t, 'W').pose;
    place(web.group, wp, web.size.w, false);
    web.group.visible = t > 2.05 && t < 3.95;
    return moving || tilting || amp > 0 || buzzOn;
  }

  function render() { renderer.render(scene, camera); }

  function progress() {
    const r = story.getBoundingClientRect();
    const vh = window.innerHeight || 1;
    return clamp(-r.top / vh, 0, 4);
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
    if (dirty || active) { render(); dirty = false; frames.push(performance.now() - c0); if (frames.length > 600) frames.shift(); }
    if (active || dirty) schedule();
    else last = 0; // idle: wait for scroll, pointer or resize
  }
  function schedule() { if (!raf && visible && !document.hidden) raf = requestAnimationFrame(frame); }
  const wakeUp = () => { dirty = true; schedule(); };

  if (poster) {
    // Capture mode: one still frame at a chapter's resting state.
    t = poster.t;
    resize();
    update(0);
    render();
    const rect = boundsOf(poster.objects.map((k) => (k === 'W' ? web.group : phones[k].group)));
    return { rect, canvas };
  }

  function boundsOf(objs) {
    const box = new THREE.Box3();
    for (const o of objs) box.expandByObject(o);
    const pts = [];
    for (const x of [box.min.x, box.max.x]) for (const y of [box.min.y, box.max.y]) for (const z of [box.min.z, box.max.z]) pts.push(new THREE.Vector3(x, y, z).project(camera));
    const xs = pts.map((p) => (p.x + 1) / 2), ys = pts.map((p) => (1 - p.y) / 2);
    return { x: Math.min(...xs), y: Math.min(...ys), w: Math.max(...xs) - Math.min(...xs), h: Math.max(...ys) - Math.min(...ys) };
  }

  resize();
  t = progress();
  update(0);
  for (const k of ['A', 'B', 'C']) wake[k].snap();
  sw.snap(); row.snap(); ringBack.snap();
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
