// A phone modelled in code (no third-party model, no particular product's shape). Units are millimetres.
// Built like a real slab phone: a metal frame whose side is a flat band with a small chamfer on each edge, a front glass
// and a back glass set into it (so a thin line shows where glass meets metal), the display under the front glass with a
// ~1.4mm bezel and corners concentric with the body, a punch-hole camera, a glass layer that reflects the environment
// (Fresnel: faint face-on, stronger at grazing angles, also on a dark screen), side keys, a USB-C port, speaker and mic
// holes, antenna breaks, a slim two-lens camera island on the back, and a soft contact shadow.
import * as THREE from 'three';
import { mergeGeometries } from 'three/examples/jsm/utils/BufferGeometryUtils.js';

export const PHONE = { w: 72, h: 156, d: 8, r: 10.5 };
const CH = 0.45;                         // frame chamfer
const GLASS_IN = 0.45;                   // glass sits this far inside the frame outline
const BEZEL = 1.35;                      // display to glass edge, sides
// The captures are 720 x 1600 (9:20): the display keeps that ratio inside the bezel.
const GW = PHONE.w - GLASS_IN * 2, GH = PHONE.h - GLASS_IN * 2, GR = PHONE.r - GLASS_IN;
export const SCREEN = { w: GW - BEZEL * 2, h: (GW - BEZEL * 2) / 0.45, r: GR - BEZEL };

function roundedRect(w, h, r, x0 = 0, y0 = 0) {
  const s = new THREE.Shape();
  const x = x0 - w / 2, y = y0 - h / 2;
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
export function roundedPlane(w, h, r, segments = 12) {
  const g = new THREE.ShapeGeometry(roundedRect(w, h, r), segments);
  const pos = g.attributes.position, uv = g.attributes.uv;
  for (let i = 0; i < pos.count; i++) uv.setXY(i, pos.getX(i) / w + 0.5, pos.getY(i) / h + 0.5);
  return g;
}

/** A slab with a one-segment chamfer: flat faces, flat sides, a small 45° edge. Centred on z = 0. */
function chamferSlab(w, h, r, depth, ch, curve = 24) {
  const g = new THREE.ExtrudeGeometry(roundedRect(w - ch * 2, h - ch * 2, Math.max(0.1, r - ch)), {
    depth: Math.max(0.01, depth - ch * 2), bevelEnabled: true, bevelThickness: ch, bevelSize: ch, bevelSegments: 1, curveSegments: curve,
  });
  g.translate(0, 0, -Math.max(0.01, depth - ch * 2) / 2);
  return g;
}

const strip = (g) => { // merge-friendly: same attributes, no groups
  const out = g.index ? g.toNonIndexed() : g;
  out.clearGroups();
  for (const k of Object.keys(out.attributes)) if (!['position', 'normal', 'uv'].includes(k)) out.deleteAttribute(k);
  return out;
};

let sheenTex = null;
function sheen() {
  if (sheenTex) return sheenTex;
  const c = document.createElement('canvas');
  c.width = 128; c.height = 256;
  const x = c.getContext('2d');
  x.fillStyle = '#000';
  x.fillRect(0, 0, 128, 256);
  // One soft band from the upper left, and a little light along the top edge.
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
  sheenTex = new THREE.CanvasTexture(c);
  sheenTex.colorSpace = THREE.SRGBColorSpace;
  return sheenTex;
}

let shadowTex = null;
function contactShadow() {
  if (shadowTex) return shadowTex;
  const c = document.createElement('canvas');
  c.width = 256; c.height = 64;
  const x = c.getContext('2d');
  const g = x.createRadialGradient(128, 32, 0, 128, 32, 128);
  g.addColorStop(0, 'rgba(0,0,0,.55)');
  g.addColorStop(0.35, 'rgba(0,0,0,.28)');
  g.addColorStop(1, 'rgba(0,0,0,0)');
  x.setTransform(1, 0, 0, 0.25, 0, 24);   // squash the circle into a flat ellipse
  x.fillStyle = g;
  x.fillRect(0, 0, 256, 256);
  shadowTex = new THREE.CanvasTexture(c);
  return shadowTex;
}

export function makeMaterials(env) {
  return {
    frame: new THREE.MeshStandardMaterial({ color: 0xa3a6ad, metalness: 1, roughness: 0.22, envMap: env, envMapIntensity: 1.25 }),
    frameCap: new THREE.MeshStandardMaterial({ color: 0x111215, metalness: 0.6, roughness: 0.4, envMap: env }),
    front: new THREE.MeshStandardMaterial({ color: 0x030405, metalness: 0, roughness: 0.04, envMap: env, envMapIntensity: 1.2 }),
    back: new THREE.MeshStandardMaterial({ color: 0x1d2025, metalness: 0.1, roughness: 0.42, envMap: env, envMapIntensity: 0.32 }),
    island: new THREE.MeshStandardMaterial({ color: 0x0e0f12, metalness: 0.2, roughness: 0.25, envMap: env, envMapIntensity: 0.35 }),
    ring: new THREE.MeshStandardMaterial({ color: 0x7c8087, metalness: 1, roughness: 0.3, envMap: env, envMapIntensity: 0.8 }),
    lens: new THREE.MeshStandardMaterial({ color: 0x020203, metalness: 0, roughness: 0.06, envMap: env, envMapIntensity: 0.45 }),
    pupil: new THREE.MeshStandardMaterial({ color: 0x070b18, metalness: 0, roughness: 0.15, envMap: env, envMapIntensity: 0.3 }),
    flash: new THREE.MeshStandardMaterial({ color: 0xd9d3c6, metalness: 0, roughness: 0.4, envMap: env }),
    detail: new THREE.MeshStandardMaterial({ color: 0x050506, metalness: 0, roughness: 0.6 }),
    // The glass over the display: black, so it adds only what it reflects (additive), as glass does over a lit screen.
    // A faint diagonal sheen is painted into its emissive map, fixed to the glass, under the moving reflections.
    reflect: new THREE.MeshStandardMaterial({ color: 0x000000, metalness: 0, roughness: 0.05, envMap: env, envMapIntensity: 2.2,
      emissive: 0xffffff, emissiveMap: sheen(), emissiveIntensity: 1, transparent: true, blending: THREE.AdditiveBlending, depthWrite: false }),
    shadow: new THREE.MeshBasicMaterial({ map: contactShadow(), transparent: true, depthWrite: false, opacity: 0.85 }),
  };
}

/**
 * One phone. Returns { group (place it), inner (shake it), screen, top, shadow }: screen and top are the two display layers
 * (top cross-fades a second capture over the first); display brightness is the material colour (black = off).
 */
export function makePhone(mats) {
  const { w, h, d, r } = PHONE;
  const inner = new THREE.Group();

  // Frame: flat side band with a small chamfer front and back. Its two faces are hidden under the glasses.
  inner.add(new THREE.Mesh(chamferSlab(w, h, r, d, CH), [mats.frameCap, mats.frame]));
  // Keys on the right edge (power and volume), slim rounded bars.
  const keys = [[30, 15], [54, 26]].map(([y, len]) => {
    const k = chamferSlab(1.1, len, 0.5, 2.4, 0.18, 6);
    k.translate(w / 2 + 0.05, y, 0);
    return strip(k);
  });
  inner.add(new THREE.Mesh(mergeGeometries(keys), mats.frame));

  // Front glass, set into the frame: its chamfered edge and the frame lip make the boundary line.
  const glassD = 0.7;
  const front = new THREE.Mesh(chamferSlab(GW, GH, GR, glassD, 0.22), mats.front);
  const frontTop = d / 2 + 0.25;
  front.position.z = frontTop - glassD / 2;
  inner.add(front);
  // Back glass with a clear coat: a fine reflection over the dark tint.
  const back = new THREE.Mesh(chamferSlab(GW, GH, GR, glassD, 0.22), mats.back);
  back.position.z = -(frontTop - glassD / 2);
  inner.add(back);

  // Display (two layers for cross-fades), then the punch hole, then the reflecting glass over everything.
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

  // Small dark details, one draw call: punch hole, USB-C port, speaker and mic holes, antenna breaks.
  const details = [];
  const hole = new THREE.CircleGeometry(1.45, 28);
  hole.translate(0, SCREEN.h / 2 - 4.2, frontTop + 0.06);
  details.push(strip(hole));
  const bottom = (geo, x) => { geo.rotateX(Math.PI / 2); geo.translate(x, -h / 2 - 0.02, 0); details.push(strip(geo)); };
  bottom(new THREE.ShapeGeometry(roundedRect(8.6, 2.7, 1.3), 8), 0);
  for (let i = 0; i < 6; i++) bottom(new THREE.CircleGeometry(0.55, 10), 9 + i * 2.1);
  bottom(new THREE.CircleGeometry(0.5, 10), -10);
  for (const [x, y, side] of [[1, 62, 1], [1, -62, 1], [-1, 62, -1], [-1, -62, -1]]) {
    const b = new THREE.PlaneGeometry(d - 1.4, 0.9);
    b.rotateY(side * Math.PI / 2);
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

  // Camera island: a slim vertical plate with two lenses and a flash beside it (top left, seen from the back).
  const ix = w / 2 - 13, iy = h / 2 - 22;
  const islandD = 0.9;
  const island = new THREE.Mesh(chamferSlab(15.5, 31, 7.75, islandD, 0.3, 16), mats.island);
  const backFace = -(frontTop);
  island.position.set(ix, iy, backFace - islandD / 2 + 0.15);
  inner.add(island);
  const islandFace = backFace - islandD + 0.15;
  const rings = [], glasses = [], pupils = [];
  for (const dy of [6.6, -6.6]) {
    const ring = new THREE.CylinderGeometry(5.3, 5.3, 0.7, 40, 1, true);
    ring.rotateX(Math.PI / 2);
    ring.translate(ix, iy + dy, islandFace - 0.3);
    rings.push(strip(ring));
    const rim = new THREE.RingGeometry(4.5, 5.3, 40);
    rim.rotateY(Math.PI);
    rim.translate(ix, iy + dy, islandFace - 0.65);
    rings.push(strip(rim));
    const glass = new THREE.CircleGeometry(4.5, 40);
    glass.rotateY(Math.PI);
    glass.translate(ix, iy + dy, islandFace - 0.55);
    glasses.push(strip(glass));
    const pupil = new THREE.CircleGeometry(1.9, 28);
    pupil.rotateY(Math.PI);
    pupil.translate(ix, iy + dy, islandFace - 0.58);
    pupils.push(strip(pupil));
  }
  inner.add(new THREE.Mesh(mergeGeometries(rings), mats.ring));
  inner.add(new THREE.Mesh(mergeGeometries(glasses), mats.lens));
  inner.add(new THREE.Mesh(mergeGeometries(pupils), mats.pupil));
  const flash = new THREE.CircleGeometry(1.5, 20);
  flash.rotateY(Math.PI);
  flash.translate(ix - 12, iy + 10, backFace - 0.02);
  inner.add(new THREE.Mesh(flash, mats.flash));

  // Outer group: placed by the stage. The contact shadow stays with it (not with the buzzing inner group).
  const group = new THREE.Group();
  group.add(inner);
  const shadow = new THREE.Mesh(new THREE.PlaneGeometry(108, 30), mats.shadow);
  shadow.rotation.x = -Math.PI / 2;
  shadow.position.y = -h / 2 - 1.2;
  shadow.renderOrder = -1;
  group.add(shadow);
  return { group, inner, screen, top, shadow };
}

/** The browser window for the web schedule: a light frame with the capture inset. */
export function makeWebPanel(mats, aspect) {
  const W = 300, H = W / aspect + 16, r = 9;
  const group = new THREE.Group();
  const frameMat = new THREE.MeshStandardMaterial({ color: 0xf3f1ee, metalness: 0, roughness: 0.5, envMap: mats.frame.envMap });
  group.add(new THREE.Mesh(chamferSlab(W, H, r, 4, 0.6, 12), frameMat));
  const screenMat = new THREE.MeshBasicMaterial({ color: 0xffffff, toneMapped: false });
  const screen = new THREE.Mesh(roundedPlane(W - 10, (W - 10) / aspect, 4), screenMat);
  screen.position.set(0, -3, 2.05);
  group.add(screen);
  const bar = new THREE.Mesh(roundedPlane(W - 10, 0.6, 0.29), new THREE.MeshBasicMaterial({ color: 0xe4ded7 }));
  bar.position.set(0, H / 2 - 9, 2.06);
  group.add(bar);
  return { group, screen, size: { w: W, h: H } };
}
