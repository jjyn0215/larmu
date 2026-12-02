/*
 * The landing's phone, modelled in code (design/web-v3/landing-motion/claude3; no third-party model, no particular product's
 * shape). Units are millimetres. A metal frame whose side is a flat band with a small chamfer on each edge, front and back
 * glasses set into it (a thin line shows where glass meets metal), the display under the front glass with a 1.35mm bezel and
 * corners concentric with the body, a punch hole, a glass layer that reflects the environment (faint face-on, stronger at
 * grazing angles, also on a dark screen), side keys, a USB-C port, speaker and mic holes, antenna breaks, a slim two-lens
 * camera island on the back, and a soft contact shadow.
 */
import * as THREE from 'three';
import { mergeGeometries } from 'three/examples/jsm/utils/BufferGeometryUtils.js';

export const PHONE = { w: 72, h: 156, d: 8, r: 10.5 };
const CH = 0.45; // frame chamfer
const GLASS_IN = 0.45; // the glasses sit this far inside the frame outline
const BEZEL = 1.35; // display to glass edge, at the sides
// The captures are 720 × 1600 (9:20): the display keeps that ratio inside the bezel.
const GW = PHONE.w - GLASS_IN * 2, GH = PHONE.h - GLASS_IN * 2, GR = PHONE.r - GLASS_IN;
export const SCREEN = { w: GW - BEZEL * 2, h: (GW - BEZEL * 2) / 0.45, r: GR - BEZEL };

function roundedRect(w: number, h: number, r: number): THREE.Shape {
  const s = new THREE.Shape();
  const x = -w / 2, y = -h / 2;
  s.moveTo(x + r, y);
  s.lineTo(x + w - r, y);
  s.absarc(x + w - r, y + r, r, -Math.PI / 2, 0, false);
  s.lineTo(x + w, y + h - r);
  s.absarc(x + w - r, y + h - r, r, 0, Math.PI / 2, false);
  s.lineTo(x + r, y + h);
  s.absarc(x + r, y + h - r, r, Math.PI / 2, Math.PI, false);
  s.lineTo(x, y + r);
  s.absarc(x + r, y + r, r, Math.PI, Math.PI * 1.5, false);
  return s;
}

/** A flat rounded rectangle whose UVs run 0..1 across it (ShapeGeometry gives raw x/y). */
export function roundedPlane(w: number, h: number, r: number, segments = 12): THREE.BufferGeometry {
  const g = new THREE.ShapeGeometry(roundedRect(w, h, r), segments);
  const pos = g.attributes.position, uv = g.attributes.uv;
  for (let i = 0; i < pos.count; i++) uv.setXY(i, pos.getX(i) / w + 0.5, pos.getY(i) / h + 0.5);
  return g;
}

/** A slab with a one-segment chamfer: flat faces, flat sides, a small 45° edge. Centred on z = 0. */
function chamferSlab(w: number, h: number, r: number, depth: number, ch: number, curve = 24): THREE.BufferGeometry {
  const inner = Math.max(0.01, depth - ch * 2);
  const g = new THREE.ExtrudeGeometry(roundedRect(w - ch * 2, h - ch * 2, Math.max(0.1, r - ch)), {
    depth: inner, bevelEnabled: true, bevelThickness: ch, bevelSize: ch, bevelSegments: 1, curveSegments: curve,
  });
  g.translate(0, 0, -inner / 2);
  return g;
}

/** Merge-friendly: no index, no groups, the same attributes. */
function strip(g: THREE.BufferGeometry): THREE.BufferGeometry {
  const out = g.index ? g.toNonIndexed() : g;
  out.clearGroups();
  for (const k of Object.keys(out.attributes)) if (!['position', 'normal', 'uv'].includes(k)) out.deleteAttribute(k);
  return out;
}

function canvasTexture(w: number, h: number, paint: (x: CanvasRenderingContext2D) => void, srgb = false): THREE.CanvasTexture {
  const c = document.createElement('canvas');
  c.width = w; c.height = h;
  paint(c.getContext('2d')!);
  const tex = new THREE.CanvasTexture(c);
  if (srgb) tex.colorSpace = THREE.SRGBColorSpace;
  return tex;
}

/** One soft band from the upper left and a little light along the top edge, fixed to the screen glass. */
const sheen = () => canvasTexture(128, 256, (x) => {
  x.fillStyle = '#000';
  x.fillRect(0, 0, 128, 256);
  const g = x.createLinearGradient(0, 30, 128, 150);
  g.addColorStop(0, 'rgba(255,255,255,0)');
  g.addColorStop(0.42, 'rgba(255,255,255,.035)');
  g.addColorStop(0.5, 'rgba(255,255,255,.075)');
  g.addColorStop(0.58, 'rgba(255,255,255,.035)');
  g.addColorStop(1, 'rgba(255,255,255,0)');
  x.fillStyle = g;
  x.fillRect(0, 0, 128, 256);
  const t = x.createLinearGradient(0, 0, 0, 40);
  t.addColorStop(0, 'rgba(255,255,255,.05)');
  t.addColorStop(1, 'rgba(255,255,255,0)');
  x.fillStyle = t;
  x.fillRect(0, 0, 128, 40);
}, true);

/** A soft flat ellipse: the contact shadow under each phone. */
const contactShadow = () => canvasTexture(256, 64, (x) => {
  const g = x.createRadialGradient(128, 32, 0, 128, 32, 128);
  g.addColorStop(0, 'rgba(0,0,0,.55)');
  g.addColorStop(0.35, 'rgba(0,0,0,.28)');
  g.addColorStop(1, 'rgba(0,0,0,0)');
  x.setTransform(1, 0, 0, 0.25, 0, 24);
  x.fillStyle = g;
  x.fillRect(0, 0, 256, 256);
});

export type Materials = ReturnType<typeof makeMaterials>;

export function makeMaterials(env: THREE.Texture) {
  const std = (p: THREE.MeshStandardMaterialParameters) => new THREE.MeshStandardMaterial({ envMap: env, ...p });
  return {
    env,
    frame: std({ color: 0xa3a6ad, metalness: 1, roughness: 0.22, envMapIntensity: 1.25 }),
    frameCap: std({ color: 0x111215, metalness: 0.6, roughness: 0.4 }),
    front: std({ color: 0x030405, metalness: 0, roughness: 0.04, envMapIntensity: 1.2 }),
    back: std({ color: 0x1d2025, metalness: 0.1, roughness: 0.42, envMapIntensity: 0.32 }),
    island: std({ color: 0x0e0f12, metalness: 0.2, roughness: 0.25, envMapIntensity: 0.35 }),
    ring: std({ color: 0x7c8087, metalness: 1, roughness: 0.3, envMapIntensity: 0.8 }),
    lens: std({ color: 0x020203, metalness: 0, roughness: 0.06, envMapIntensity: 0.45 }),
    pupil: std({ color: 0x070b18, metalness: 0, roughness: 0.15, envMapIntensity: 0.3 }),
    flash: std({ color: 0xd9d3c6, metalness: 0, roughness: 0.4 }),
    detail: new THREE.MeshStandardMaterial({ color: 0x050506, metalness: 0, roughness: 0.6 }),
    // The glass over the display: black, so it adds only what it reflects (additive), as glass does over a lit screen.
    reflect: std({ color: 0x000000, metalness: 0, roughness: 0.05, envMapIntensity: 2.2, emissive: 0xffffff, emissiveMap: sheen(),
      emissiveIntensity: 1, transparent: true, blending: THREE.AdditiveBlending, depthWrite: false }),
    shadow: new THREE.MeshBasicMaterial({ map: contactShadow(), transparent: true, depthWrite: false, opacity: 0.85 }),
  };
}

export type Phone = {
  /** Placed by the stage; the contact shadow rides on it. */
  group: THREE.Group;
  /** Shaken while it buzzes. */
  inner: THREE.Group;
  /** The display's two layers: [top] cross-fades a second capture over [screen]. Brightness is the colour (black = off). */
  screen: THREE.Mesh<THREE.BufferGeometry, THREE.MeshBasicMaterial>;
  top: THREE.Mesh<THREE.BufferGeometry, THREE.MeshBasicMaterial>;
};

export function makePhone(mats: Materials): Phone {
  const { w, h, d, r } = PHONE;
  const inner = new THREE.Group();

  // Frame: flat side band with a small chamfer front and back. Its two faces are hidden under the glasses.
  inner.add(new THREE.Mesh(chamferSlab(w, h, r, d, CH), [mats.frameCap, mats.frame]));
  // Keys on the right edge (power and volume), slim rounded bars.
  const keys = ([[30, 15], [54, 26]] as const).map(([y, len]) => {
    const k = chamferSlab(1.1, len, 0.5, 2.4, 0.18, 6);
    k.translate(w / 2 + 0.05, y, 0);
    return strip(k);
  });
  inner.add(new THREE.Mesh(mergeGeometries(keys), mats.frame));

  // Front glass, set into the frame (its chamfered edge and the frame lip make the boundary line), and the back glass.
  const glassD = 0.7;
  const frontTop = d / 2 + 0.25;
  const front = new THREE.Mesh(chamferSlab(GW, GH, GR, glassD, 0.22), mats.front);
  front.position.z = frontTop - glassD / 2;
  inner.add(front);
  const back = new THREE.Mesh(chamferSlab(GW, GH, GR, glassD, 0.22), mats.back);
  back.position.z = -(frontTop - glassD / 2);
  inner.add(back);

  // Display (two layers for cross-fades), the punch hole, then the reflecting glass over everything.
  const screenGeo = roundedPlane(SCREEN.w, SCREEN.h, SCREEN.r);
  const screen = new THREE.Mesh(screenGeo, new THREE.MeshBasicMaterial({ color: 0xffffff, toneMapped: false }));
  screen.position.z = frontTop + 0.02;
  inner.add(screen);
  const top = new THREE.Mesh(screenGeo, new THREE.MeshBasicMaterial({ color: 0xffffff, toneMapped: false, transparent: true, opacity: 0, depthWrite: false }));
  top.position.z = frontTop + 0.04;
  top.renderOrder = 2;
  inner.add(top);
  const reflect = new THREE.Mesh(roundedPlane(GW - 0.5, GH - 0.5, GR - 0.25), mats.reflect);
  reflect.position.z = frontTop + 0.09;
  reflect.renderOrder = 3;
  inner.add(reflect);

  // Small dark details in one draw call: punch hole, USB-C port, speaker and mic holes, antenna breaks.
  const details: THREE.BufferGeometry[] = [];
  const hole = new THREE.CircleGeometry(1.45, 28);
  hole.translate(0, SCREEN.h / 2 - 4.2, frontTop + 0.06);
  details.push(strip(hole));
  const bottom = (geo: THREE.BufferGeometry, x: number) => { geo.rotateX(Math.PI / 2); geo.translate(x, -h / 2 - 0.02, 0); details.push(strip(geo)); };
  bottom(new THREE.ShapeGeometry(roundedRect(8.6, 2.7, 1.3), 8), 0);
  for (let i = 0; i < 6; i++) bottom(new THREE.CircleGeometry(0.55, 10), 9 + i * 2.1);
  bottom(new THREE.CircleGeometry(0.5, 10), -10);
  for (const [x, y] of [[1, 62], [1, -62], [-1, 62], [-1, -62]] as const) {
    const b = new THREE.PlaneGeometry(d - 1.4, 0.9);
    b.rotateY(x * Math.PI / 2);
    b.translate(x * (w / 2 + 0.02), y, 0);
    details.push(strip(b));
  }
  for (const y of [h / 2 + 0.02, -h / 2 - 0.02]) {
    const b = new THREE.PlaneGeometry(0.9, d - 1.4);
    b.rotateX(Math.sign(y) * -Math.PI / 2);
    b.translate(w / 2 - 14, y, 0);
    details.push(strip(b));
  }
  inner.add(new THREE.Mesh(mergeGeometries(details), mats.detail));

  // Camera island: a slim vertical plate with two lenses, and a flash beside it (top left, seen from the back).
  const ix = w / 2 - 13, iy = h / 2 - 22, islandD = 0.9, backFace = -frontTop;
  const island = new THREE.Mesh(chamferSlab(15.5, 31, 7.75, islandD, 0.3, 16), mats.island);
  island.position.set(ix, iy, backFace - islandD / 2 + 0.15);
  inner.add(island);
  const islandFace = backFace - islandD + 0.15;
  const rings: THREE.BufferGeometry[] = [], glasses: THREE.BufferGeometry[] = [], pupils: THREE.BufferGeometry[] = [];
  const facing = <G extends THREE.BufferGeometry>(g: G, y: number, z: number) => { g.rotateY(Math.PI); g.translate(ix, y, z); return strip(g); };
  for (const dy of [6.6, -6.6]) {
    const tube = new THREE.CylinderGeometry(5.3, 5.3, 0.7, 40, 1, true);
    tube.rotateX(Math.PI / 2);
    tube.translate(ix, iy + dy, islandFace - 0.3);
    rings.push(strip(tube));
    rings.push(facing(new THREE.RingGeometry(4.5, 5.3, 40), iy + dy, islandFace - 0.65));
    glasses.push(facing(new THREE.CircleGeometry(4.5, 40), iy + dy, islandFace - 0.55));
    pupils.push(facing(new THREE.CircleGeometry(1.9, 28), iy + dy, islandFace - 0.58));
  }
  inner.add(new THREE.Mesh(mergeGeometries(rings), mats.ring));
  inner.add(new THREE.Mesh(mergeGeometries(glasses), mats.lens));
  inner.add(new THREE.Mesh(mergeGeometries(pupils), mats.pupil));
  const flash = new THREE.CircleGeometry(1.5, 20);
  flash.rotateY(Math.PI);
  flash.translate(ix - 12, iy + 10, backFace - 0.02);
  inner.add(new THREE.Mesh(flash, mats.flash));

  // The contact shadow stays with the placed group, not with the buzzing inner one.
  const group = new THREE.Group();
  group.add(inner);
  const shadow = new THREE.Mesh(new THREE.PlaneGeometry(108, 30), mats.shadow);
  shadow.rotation.x = -Math.PI / 2;
  shadow.position.y = -h / 2 - 1.2;
  shadow.renderOrder = -1;
  group.add(shadow);
  return { group, inner, screen, top };
}

export type WebPanel = { group: THREE.Group; screen: THREE.Mesh<THREE.BufferGeometry, THREE.MeshBasicMaterial>; width: number };

/** The browser window for the web schedule: a light frame with the capture inset. */
export function makeWebPanel(mats: Materials, aspect: number): WebPanel {
  const W = 300, H = W / aspect + 16;
  const group = new THREE.Group();
  group.add(new THREE.Mesh(chamferSlab(W, H, 9, 4, 0.6, 12), new THREE.MeshStandardMaterial({ color: 0xf3f1ee, metalness: 0, roughness: 0.5, envMap: mats.env })));
  const screen = new THREE.Mesh(roundedPlane(W - 10, (W - 10) / aspect, 4), new THREE.MeshBasicMaterial({ color: 0xffffff, toneMapped: false }));
  screen.position.set(0, -3, 2.05);
  group.add(screen);
  const bar = new THREE.Mesh(roundedPlane(W - 10, 0.6, 0.29), new THREE.MeshBasicMaterial({ color: 0xe4ded7 }));
  bar.position.set(0, H / 2 - 9, 2.06);
  group.add(bar);
  return { group, screen, width: W };
}
