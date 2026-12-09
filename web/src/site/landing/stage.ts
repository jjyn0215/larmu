/*
 * The landing's 3D stage (design/web-v3/landing-motion/claude3): one WebGL canvas under the chapter text, sticky for the whole
 * story. Scroll position t runs 0..8, one unit per screen (hero, same time, choose, dismiss your own, offline, web, three steps,
 * scenes, get Larmu). Every object's pose comes from keyframes in screen space, so the layout follows the viewport. What happens
 * in the product (screens waking, buzzing, a switch, a dismissal, a selected row, a screen changing) is a short timed animation
 * that starts when t crosses into its chapter; the movement between chapters is scrubbed by scroll. three.js is this module's
 * own chunk, loaded after the page is idle (landing.ts); the first paint is the pre-rendered poster of the same scene.
 *
 * The keyframes and timings must stay those of the prototype: the posters (posters/*.webp, posters.css) are rendered from it.
 *
 * GPU resources are freed when the stage cannot go on: a texture that does not load (the promise rejects, the caller shows the
 * stills), a lost WebGL context (`onLost`: the caller shows the stills), and the page being unloaded. Frames stop while the
 * tab is hidden or the page is put in the back-forward cache, and start again when it comes back.
 *
 * The phones show the app in the page's light or dark (design/landing-v4): dark the app's night captures, light its day-sky
 * ones (screens/*-light.webp, shared/ui LandingShots). Only the shown set is fetched. On a switch the screens go dark at once
 * (never the other scheme's captures), the other set loads (or was fetched ahead, `prefetch`) and lights them in one frame,
 * the old set then given back to the GPU; if it cannot load, the stage ends like a lost context (`onLost`: the caller shows
 * the stills). A set that arrives too late (switched back meanwhile, the stage ended) is freed, and so is the part of a set
 * that did load when another capture of it failed. The canvas says what its screens show (`data-screens`: light, dark,
 * none). The web window is the web's light schedule either way.
 */
import * as THREE from 'three';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';
import { makeMaterials, makePhone, makeWebPanel, PHONE, type Phone } from './phone';
import ringGroupUrl from './screens/ring-group.webp';
import ringPersonalUrl from './screens/ring-personal.webp';
import groupUrl from './screens/group.webp';
import togetherUrl from './screens/together.webp';
import membersUrl from './screens/members.webp';
import todayUrl from './screens/today.webp';
import ringGroupLightUrl from './screens/ring-group-light.webp';
import ringPersonalLightUrl from './screens/ring-personal-light.webp';
import groupLightUrl from './screens/group-light.webp';
import togetherLightUrl from './screens/together-light.webp';
import membersLightUrl from './screens/members-light.webp';
import todayLightUrl from './screens/today-light.webp';
import schedKoUrl from './screens/sched-ko.webp';
import schedEnUrl from './screens/sched-en.webp';

const FOV = 28;
const TAN = Math.tan((FOV / 2) * Math.PI / 180);
const D2R = Math.PI / 180;
const LAST = 8;

type PhonePose = { x: number; y: number; h: number; yaw: number; pitch: number; roll: number };
type PanelPose = { x: number; y: number; w: number; yaw: number; pitch: number };
type Who = 'A' | 'B' | 'C' | 'W';
type Layout = { A: PhonePose[]; B: PhonePose[]; C: PhonePose[]; W: PanelPose[] };

/** Below the frame: a phone between chapters it is not in. */
const OUT = (x: number, h: number, yaw = 0): PhonePose => ({ x, y: 1.5, h, yaw, pitch: 5, roll: 0 });
const panels = (shown: PanelPose, before: PanelPose, after: PanelPose): PanelPose[] =>
  [0, 1, 2, 3, 4].map(() => before).concat([shown], [6, 7, 8].map(() => after));

// Keyframes per chapter t = 0..8: centre x/y and height h (phones) or width w (the web window) as fractions of the viewport.
const LAYOUTS: { wide: Layout; narrow: Layout } = {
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
    W: panels({ x: .625, y: .52, w: .46, yaw: 12, pitch: 3 }, { x: .6, y: 1.6, w: .46, yaw: 12, pitch: 3 }, { x: .45, y: 1.6, w: .46, yaw: 12, pitch: 3 }),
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
    W: panels({ x: .5, y: .545, w: .92, yaw: 0, pitch: 6 }, { x: .5, y: 1.7, w: .92, yaw: 0, pitch: 6 }, { x: .5, y: 1.7, w: .92, yaw: 0, pitch: 6 }),
  },
};

const clamp = (v: number, a = 0, b = 1) => Math.min(b, Math.max(a, v));
const smooth = (a: number, b: number, v: number) => { const x = clamp((v - a) / (b - a)); return x * x * (3 - 2 * x); };
const easeInOut = (x: number) => (x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2);

// When, inside a chapter-to-chapter scroll, each object moves (start and length as fractions of that screen): B and C fan out
// only once the hero text has gone; the web window leaves before the steps come up.
const TIMING: Partial<Record<Who, Record<number, [number, number]>>> = { B: { 0: [0.4, 0.5] }, C: { 0: [0.4, 0.5] }, W: { 5: [0.02, 0.4] } };
function poseAt<P extends PhonePose | PanelPose>(frames: P[], t: number, who: Who): { pose: P; e: number } {
  const k = clamp(Math.floor(t), 0, frames.length - 2);
  const [from, span] = TIMING[who]?.[k] ?? [0.12, 0.76];
  const e = easeInOut(clamp((t - k - from) / span));
  const a = frames[k], b = frames[k + 1];
  const pose = {} as P;
  for (const key of Object.keys(a) as (keyof P)[]) (pose[key] as number) = (a[key] as number) + ((b[key] as number) - (a[key] as number)) * e;
  return { pose, e };
}

// The group capture's alarm switch (on) and the same screen's off switch, in capture pixels (README of design/…/claude3).
const SWITCH_ON = { x: 536, y: 637, w: 112, h: 72 };
const SWITCH_OFF = { x: 532, y: 1030, w: 112, h: 72 };
// The web schedule's 07:00 row in the 1280 × 568 capture.
const ROW = { x: 60, y: 342, w: 1160, h: 82 };

/** A short timed animation toward 0 or 1: scroll only starts product events, they play at their own speed. */
class Toggle {
  v = 0;
  target = 0;
  constructor(private readonly ms: number) {}
  step(dt: number): boolean {
    if (this.v === this.target) return false;
    const d = dt / this.ms;
    this.v = this.target > this.v ? Math.min(this.target, this.v + d) : Math.max(this.target, this.v - d);
    return true;
  }
  snap(): void { this.v = this.target; }
}

type Screen = 'ring' | 'personal' | 'group' | 'together' | 'members' | 'today';
export type Scheme = 'light' | 'dark';
/** The captures of each light or dark ('group' is the base of the painted group screen). */
const SETS: Record<Scheme, Record<Screen, string>> = {
  dark: { ring: ringGroupUrl, personal: ringPersonalUrl, group: groupUrl, together: togetherUrl, members: membersUrl, today: todayUrl },
  light: { ring: ringGroupLightUrl, personal: ringPersonalLightUrl, group: groupLightUrl, together: togetherLightUrl, members: membersLightUrl, today: todayLightUrl },
};
const SCREENS = Object.keys(SETS.dark) as Screen[];

/** Frees everything the scene holds on the GPU (geometries, materials, their textures) and the renderer itself. */
function disposeScene(scene: THREE.Scene, renderer: THREE.WebGLRenderer, extra: THREE.Texture[]): void {
  const textures = new Set<THREE.Texture>(extra);
  scene.traverse((o) => {
    const mesh = o as THREE.Mesh;
    mesh.geometry?.dispose();
    for (const m of ([] as THREE.Material[]).concat(mesh.material ?? [])) {
      for (const v of Object.values(m)) if (v instanceof THREE.Texture) textures.add(v);
      m.dispose();
    }
  });
  for (const t of textures) t.dispose();
  renderer.dispose();
}

export type StageOptions = { onLost?: () => void; scheme?: Scheme };
export type StageControl = {
  /** Shows the phones in [scheme]'s captures (fetched first if they are not yet). */
  setScheme: (scheme: Scheme) => void;
  /** Fetches [scheme]'s captures ahead of a switch. */
  prefetch: (scheme: Scheme) => void;
};

export async function startStage(canvas: HTMLCanvasElement, story: HTMLElement, lang: 'ko' | 'en', opts: StageOptions = {}): Promise<StageControl> {
  const narrowMQ = matchMedia('(max-aspect-ratio: 11/10)');
  const fineMQ = matchMedia('(hover: hover) and (pointer: fine)');
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, alpha: true, powerPreference: 'high-performance' });
  renderer.setClearColor(0x000000, 0);
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;

  const scene = new THREE.Scene();
  // The studio light for reflections, prefiltered once; the generator and the room are not needed after that.
  const pmrem = new THREE.PMREMGenerator(renderer);
  const room = new RoomEnvironment();
  const env = pmrem.fromScene(room, 0.04).texture;
  room.dispose();
  pmrem.dispose();
  scene.environment = env;
  const key = new THREE.DirectionalLight(0xffffff, 1.4);
  key.position.set(-300, 500, 400);
  scene.add(key);
  // A cool rim from behind on the right: draws the frame's edge and chamfer against a dark sky.
  const rim = new THREE.DirectionalLight(0xdfe6ff, 1.1);
  rim.position.set(500, 260, -420);
  scene.add(rim);
  // Near plane far from the eye: the display sits a fraction of a millimetre over the glass, which needs the depth precision.
  const camera = new THREE.PerspectiveCamera(FOV, 1, 150, 9000);

  const loader = new THREE.TextureLoader();
  const anisotropy = Math.min(8, renderer.capabilities.getMaxAnisotropy());
  const loaded = new Set<THREE.Texture>();
  let stopped = false;
  const free = (tex: THREE.Texture) => { tex.dispose(); loaded.delete(tex); };
  const load = (url: string) => loader.loadAsync(url).then((tex) => {
    // The stage ended while it loaded: nothing will draw it or free it later.
    if (stopped) { tex.dispose(); throw new Error('stage stopped'); }
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.anisotropy = anisotropy;
    loaded.add(tex);
    return tex;
  });
  // One light or dark's captures, fetched once (a failed fetch may be asked again). All or nothing: when one capture fails,
  // the ones that did load are freed.
  const sets: Partial<Record<Scheme, Promise<Record<Screen, THREE.Texture>>>> = {};
  const fetchSet = (scheme: Scheme) => (sets[scheme] ??= Promise.allSettled(SCREENS.map((k) => load(SETS[scheme][k]))).then((all) => {
    const failed = all.find((r): r is PromiseRejectedResult => r.status === 'rejected');
    if (failed) {
      for (const r of all) if (r.status === 'fulfilled') free(r.value);
      delete sets[scheme];
      throw failed.reason;
    }
    return Object.fromEntries(SCREENS.map((k, i) => [k, (all[i] as PromiseFulfilledResult<THREE.Texture>).value])) as Record<Screen, THREE.Texture>;
  }));
  const freeSet = (set: Record<Screen, THREE.Texture>) => { for (const tex of Object.values(set)) free(tex); };
  let scheme: Scheme = opts.scheme ?? 'dark';
  let shots: Record<Screen, THREE.Texture>;
  let sched: THREE.Texture;
  try {
    [shots, sched] = await Promise.all([fetchSet(scheme), load(lang === 'en' ? schedEnUrl : schedKoUrl)]);
  } catch (e) {
    // A capture did not load: nothing of the stage is shown, so nothing of it is kept (nor what is still on its way).
    stopped = true;
    disposeScene(scene, renderer, [env, ...loaded]);
    throw e;
  }
  let groupImg = shots.group;
  /** The scheme whose captures the screens show now; null between two schemes (screens off). */
  let shown: Scheme | null = scheme;
  canvas.dataset.screens = scheme;

  function painted(w: number, h: number) {
    const c = document.createElement('canvas');
    c.width = w; c.height = h;
    const tex = new THREE.CanvasTexture(c);
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.anisotropy = anisotropy;
    return { tex, ctx: c.getContext('2d')! };
  }
  const image = (t: THREE.Texture) => t.image as CanvasImageSource;
  // The group screen, whose alarm switch can be off: the same screen's own off switch is drawn over it.
  const group = painted(720, 1600);
  const paintGroup = (on: number) => {
    group.ctx.globalAlpha = 1;
    group.ctx.drawImage(image(groupImg), 0, 0);
    group.ctx.globalAlpha = 1 - on;
    group.ctx.drawImage(image(groupImg), SWITCH_OFF.x, SWITCH_OFF.y, SWITCH_OFF.w, SWITCH_OFF.h, SWITCH_ON.x, SWITCH_ON.y, SWITCH_ON.w, SWITCH_ON.h);
    group.ctx.globalAlpha = 1;
    group.tex.needsUpdate = true;
  };
  // The web schedule, whose 07:00 row can be selected (the web's light peach under the ink and a start edge).
  const web = painted(1280, 568);
  const paintWeb = (sel: number) => {
    const c = web.ctx;
    c.globalCompositeOperation = 'source-over';
    c.drawImage(image(sched), 0, 0);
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
  };
  const TEX: Record<Screen, THREE.Texture> = { ...shots, group: group.tex };

  const mats = makeMaterials(env);
  const phones: Record<'A' | 'B' | 'C', Phone> = { A: makePhone(mats), B: makePhone(mats), C: makePhone(mats) };
  for (const p of Object.values(phones)) scene.add(p.group);
  const panel = makeWebPanel(mats, 1280 / 568);
  panel.screen.material.map = web.tex;
  scene.add(panel.group);

  let layout = LAYOUTS.wide;
  // Which capture each phone shows at scroll t. A changes behind its back while it turns for "choose".
  const screenFor = (k: 'A' | 'B' | 'C', t: number, dismissed: boolean): Screen => {
    if (k === 'A') {
      if (dismissed && t >= 2.92 && t < 3.5) return 'today'; // dismissed: back to Today, its next alarm on top
      if (t < 1) return 'ring';
      if (t < 2) return poseAt(layout.A, t, 'A').e >= 0.5 ? 'group' : 'ring';
      if (t < 2.5) return 'group';
      if (t < 4.5) return 'ring';
      if (t < 5.5) return 'personal'; // the web chapter: the same 07:00 alarm as the selected row
      return 'members';
    }
    if (t < 5) return 'ring';
    return k === 'B' ? 'together' : 'group';
  };
  // A screen change: the new capture fades in over the old one (180ms), then becomes the base.
  const screens = Object.fromEntries((['A', 'B', 'C'] as const).map((k) => [k, { base: null as Screen | null, next: null as Screen | null, fade: new Toggle(180) }])) as
    Record<'A' | 'B' | 'C', { base: Screen | null; next: Screen | null; fade: Toggle }>;
  const updateScreen = (k: 'A' | 'B' | 'C', t: number, dismissed: boolean) => {
    const s = screens[k], p = phones[k], want = screenFor(k, t, dismissed);
    const swapBehind = k === 'A' && t >= 1 && t < 2;
    if (s.base === null || swapBehind) {
      if (s.base !== want) { s.base = want; s.next = null; s.fade.v = 0; s.fade.target = 0; }
    } else if (want !== s.base && want !== s.next) {
      s.next = want; s.fade.v = 0; s.fade.target = 1;
    } else if (want === s.base && s.next) {
      s.next = null; s.fade.v = 0; s.fade.target = 0;
    }
    if (s.next && s.fade.v >= 1) { s.base = s.next; s.next = null; s.fade.v = 0; s.fade.target = 0; }
    p.screen.material.map = TEX[s.base!];
    p.top.material.map = TEX[s.next ?? s.base!];
    p.top.material.opacity = s.next ? s.fade.v : 0;
  };

  const wake = { A: new Toggle(160), B: new Toggle(160), C: new Toggle(160) };
  const sw = new Toggle(260);
  const row = new Toggle(220);
  // "Dismiss your own": once the chapter has settled, A is dismissed 1.1s later: it stops buzzing and goes back to Today.
  let dismissSince: number | null = null;
  let t = 0, last = 0, clock = 0, raf = 0, visible = true, dirty = true;
  let pointer = { x: 0, y: 0 };
  const tilt = { x: 0, y: 0 };
  let paintedSwitch = -1, paintedRow = -1, lastAmp = -1;

  const resize = () => {
    const r = canvas.getBoundingClientRect();
    const w = Math.max(1, r.width), h = Math.max(1, r.height);
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, narrowMQ.matches ? 1.75 : 2));
    renderer.setSize(w, h, false);
    camera.aspect = w / h;
    camera.updateProjectionMatrix();
    layout = narrowMQ.matches ? LAYOUTS.narrow : LAYOUTS.wide;
    dirty = true;
  };

  const place = (obj: THREE.Object3D, p: PhonePose | PanelPose, size: number) => {
    const depth = 'h' in p ? size / (p.h * 2 * TAN) : size / (p.w * 2 * TAN * camera.aspect);
    obj.position.set((p.x - 0.5) * 2 * depth * TAN * camera.aspect, (0.5 - p.y) * 2 * depth * TAN, -depth);
    obj.rotation.set(p.pitch * D2R, p.yaw * D2R, ('roll' in p ? p.roll : 0) * D2R, 'YXZ');
  };

  // Ringing phones buzz: two 350ms pulses every 1.6s, all in step.
  const buzzAmp = (ms: number) => {
    const ph = (ms % 1600) / 1600;
    const pulse = (a: number, b: number) => smooth(a, a + 0.03, ph) * (1 - smooth(b - 0.03, b, ph));
    return Math.max(pulse(0, 0.22), pulse(0.31, 0.53));
  };

  const update = (dt: number): { go: boolean; draw: boolean } => {
    const inDismiss = t >= 2.92 && t < 3.9;
    if (inDismiss) { if (dismissSince === null) dismissSince = clock; } else dismissSince = null;
    const dismissed = inDismiss && clock - (dismissSince ?? clock) > 1100;

    wake.A.target = t < 0.25 || (t >= 0.9 && !(t >= 3.5 && t < 3.9)) ? 1 : 0;
    wake.B.target = t >= 0.9 ? 1 : 0;
    wake.C.target = t >= 0.9 ? 1 : 0;
    sw.target = (t >= 1.88 && t < 2.5) || t >= 5.9 ? 1 : 0;
    row.target = t >= 4.88 && t < 5.5 ? 1 : 0;

    let moving = false;
    for (const k of ['A', 'B', 'C'] as const) { moving = wake[k].step(dt) || moving; moving = screens[k].fade.step(dt) || moving; }
    moving = sw.step(dt) || moving;
    moving = row.step(dt) || moving;
    if (sw.v !== paintedSwitch) { paintGroup(sw.v); paintedSwitch = sw.v; }
    if (row.v !== paintedRow) { paintWeb(row.v); paintedRow = row.v; }

    const heroW = 1 - smooth(0, 0.3, t);
    tilt.x += (pointer.x - tilt.x) * 0.08;
    tilt.y += (pointer.y - tilt.y) * 0.08;
    const tilting = Math.abs(pointer.x - tilt.x) + Math.abs(pointer.y - tilt.y) > 0.001;
    const ringing = (k: 'A' | 'B' | 'C') => k === 'A'
      ? t < 0.25 || (t >= 0.9 && t < 1.5) || (t >= 2.5 && t < 3.5 && !dismissed) || (t >= 3.9 && t < 4.5)
      : (t >= 0.9 && t < 1.5) || (t >= 2.5 && t < 3.5);
    const amp0 = buzzAmp(clock);
    const shake = Math.sin(clock * 2 * Math.PI * 0.03);
    let buzzing = false;
    // Between two buzzes the ringing phones are still: frames go on (to start the next buzz on time) but draw nothing new.
    const still = amp0 === 0 && lastAmp === 0;
    lastAmp = amp0;

    for (const k of ['A', 'B', 'C'] as const) {
      const p = phones[k];
      const { pose } = poseAt(layout[k], t, k);
      if (k === 'A') { pose.yaw += tilt.x * 6 * heroW; pose.pitch += tilt.y * 4 * heroW; }
      place(p.group, pose, PHONE.h);
      const on = ringing(k);
      const amp = on ? amp0 * (k === 'A' && t < 0.25 ? 0.6 : 1) : 0;
      buzzing ||= on;
      p.inner.position.x = amp * shake * 0.45;
      p.inner.rotation.z = amp * shake * 0.6 * D2R;
      updateScreen(k, t, dismissed);
      // Between two schemes the screens are off: dark glass, never the other scheme's captures.
      const lit = shown ? wake[k].v : 0;
      p.screen.material.color.setScalar(lit);
      p.top.material.color.setScalar(lit);
      // B and C exist only while they are part of a chapter (in the hero they would only sit behind A).
      p.group.visible = k === 'A' ? pose.y < 1.4 : t > 0.02 && pose.y < 1.3;
    }
    const { pose: wp } = poseAt(layout.W, t, 'W');
    place(panel.group, wp, panel.width);
    panel.group.visible = wp.y < 1.45;
    const waiting = dismissSince !== null && clock - dismissSince < 1300;
    return { go: moving || tilting || buzzing || waiting, draw: moving || tilting || (buzzing && !still) };
  };

  const progress = () => clamp(-story.getBoundingClientRect().top / (window.innerHeight || 1), 0, LAST);

  const frame = (now: number) => {
    raf = 0;
    // Real elapsed time (capped for tab switches), so a switch takes 260ms even when frames are slow.
    const dt = last ? Math.min(now - last, 250) : 16;
    last = now;
    clock += dt;
    const nt = progress();
    if (nt !== t) { t = nt; dirty = true; }
    const { go, draw } = update(dt);
    if (dirty || draw) { renderer.render(scene, camera); dirty = false; }
    if (go) schedule(); else last = 0; // idle: wait for scroll, pointer or resize
  };
  const schedule = () => { if (!raf && !stopped && visible && !document.hidden) raf = requestAnimationFrame(frame); };
  const pause = () => { if (raf) cancelAnimationFrame(raf); raf = 0; last = 0; };
  const wakeUp = () => { dirty = true; schedule(); };

  resize();
  t = progress();
  update(0);
  for (const k of ['A', 'B', 'C'] as const) { wake[k].snap(); screens[k].fade.snap(); }
  sw.snap();
  row.snap();
  update(0);
  renderer.render(scene, camera);

  const off = new AbortController();
  const signal = off.signal;
  const resizer = new ResizeObserver(() => { resize(); wakeUp(); });
  resizer.observe(canvas);
  const seen = new IntersectionObserver(([en]) => { visible = en.isIntersecting; if (visible) wakeUp(); else pause(); });
  seen.observe(story);
  /** The end of the stage: no more frames or listeners, the GPU memory given back. */
  const stop = () => {
    if (stopped) return;
    stopped = true;
    pause();
    off.abort();
    resizer.disconnect();
    seen.disconnect();
    disposeScene(scene, renderer, [env, ...loaded, group.tex, web.tex]);
  };
  /** Draws the phones now, with what they show said on the canvas. */
  const redraw = () => {
    canvas.dataset.screens = shown ?? 'none';
    if (stopped) return;
    update(0);
    renderer.render(scene, camera);
    dirty = false;
  };
  /**
   * Light or dark: the screens go dark at once, then light up with the other captures in one frame once they are all here;
   * the ones they replace leave the GPU. Back to the scheme still loaded before the other arrived: lit again at once, the
   * other set freed when it comes. The other set failing ends the stage (the caller shows the stills).
   */
  let wanted: Scheme = scheme;
  const setScheme = (next: Scheme) => {
    if (stopped) return;
    wanted = next;
    if (next === scheme) {
      if (shown !== scheme) { shown = scheme; redraw(); }
      return;
    }
    if (shown !== null) { shown = null; redraw(); }
    void fetchSet(next).then((set) => {
      if (stopped) return; // freed with everything else by stop()
      if (wanted !== next) { freeSet(set); delete sets[next]; return; }
      const old = shots;
      shots = set;
      scheme = next;
      shown = next;
      groupImg = set.group;
      for (const k of SCREENS) if (k !== 'group') TEX[k] = set[k];
      paintGroup(sw.v);
      redraw(); // every phone's screen from the new set
      freeSet(old);
      delete sets[next === 'light' ? 'dark' : 'light'];
    }).catch(() => {
      if (stopped || wanted !== next) return;
      stop();
      opts.onLost?.();
    });
  };
  narrowMQ.addEventListener('change', () => { resize(); wakeUp(); }, { signal });
  window.addEventListener('scroll', wakeUp, { passive: true, signal });
  document.addEventListener('visibilitychange', () => { if (document.hidden) pause(); else wakeUp(); }, { signal });
  // The back-forward cache keeps the page as it is (frames stop, start again on return); a page really leaving frees the GPU.
  window.addEventListener('pagehide', (e) => { if (e.persisted) pause(); else stop(); }, { signal });
  window.addEventListener('pageshow', (e) => { if (e.persisted) wakeUp(); }, { signal });
  canvas.addEventListener('webglcontextlost', () => { stop(); opts.onLost?.(); }, { once: true });
  window.addEventListener('pointermove', (e) => {
    if (!fineMQ.matches || e.pointerType !== 'mouse') return;
    pointer = { x: (e.clientX / window.innerWidth) * 2 - 1, y: (e.clientY / window.innerHeight) * 2 - 1 };
    wakeUp();
  }, { passive: true, signal });
  schedule();
  return { setScheme, prefetch: (s) => { if (s !== scheme && !stopped) void fetchSet(s).catch(() => {}); } };
}
