// A phone modelled in code (no third-party model): a rounded aluminium frame, black front glass, the screen as an unlit
// plane carrying a real Larmu capture, a glass back with a camera island, and side keys. Units are millimetres.
import * as THREE from 'three';

export const PHONE = { w: 72, h: 156, d: 8, r: 10 };
// The captures are 720 x 1600 (9:20); the screen keeps that ratio inside a thin bezel.
export const SCREEN = { w: 66.6, h: 148, r: 7.5 };

function roundedRect(w, h, r) {
  const s = new THREE.Shape();
  const x = -w / 2, y = -h / 2;
  s.moveTo(x + r, y);
  s.lineTo(x + w - r, y);
  s.quadraticCurveTo(x + w, y, x + w, y + r);
  s.lineTo(x + w, y + h - r);
  s.quadraticCurveTo(x + w, y + h, x + w - r, y + h);
  s.lineTo(x + r, y + h);
  s.quadraticCurveTo(x, y + h, x, y + h - r);
  s.lineTo(x, y + r);
  s.quadraticCurveTo(x, y, x + r, y);
  return s;
}

/** A flat rounded rectangle whose UVs run 0..1 across it (ShapeGeometry gives raw x/y). */
export function roundedPlane(w, h, r, segments = 10) {
  const g = new THREE.ShapeGeometry(roundedRect(w, h, r), segments);
  const pos = g.attributes.position, uv = g.attributes.uv;
  for (let i = 0; i < pos.count; i++) uv.setXY(i, pos.getX(i) / w + 0.5, pos.getY(i) / h + 0.5);
  return g;
}

export function makeMaterials(env) {
  return {
    frame: new THREE.MeshStandardMaterial({ color: 0x8d9097, metalness: 1, roughness: 0.3, envMap: env }),
    front: new THREE.MeshStandardMaterial({ color: 0x050608, metalness: 0, roughness: 0.06, envMap: env }),
    back: new THREE.MeshStandardMaterial({ color: 0x17191d, metalness: 0.45, roughness: 0.42, envMap: env }),
    island: new THREE.MeshStandardMaterial({ color: 0x101114, metalness: 0.5, roughness: 0.3, envMap: env }),
    lens: new THREE.MeshStandardMaterial({ color: 0x020203, metalness: 0, roughness: 0.18, envMap: env, envMapIntensity: 0.35 }),
    ring: new THREE.MeshStandardMaterial({ color: 0x5d6067, metalness: 1, roughness: 0.3, envMap: env }),
  };
}

/**
 * One phone. Returns { group, screen, top } where screen/top are the two screen layers (the top one cross-fades a second
 * capture over the first). Screen brightness is the material colour (black = screen off).
 */
export function makePhone(mats) {
  const group = new THREE.Group();
  const { w, h, d, r } = PHONE;
  const bevel = 1.1;

  const body = new THREE.ExtrudeGeometry(roundedRect(w - bevel * 2, h - bevel * 2, r - bevel), {
    depth: d - bevel * 2, bevelEnabled: true, bevelThickness: bevel, bevelSize: bevel, bevelSegments: 4, curveSegments: 14,
  });
  body.translate(0, 0, -(d - bevel * 2) / 2);
  // Groups: 0 = the two flat faces (front glass), 1 = the sides and bevels (frame).
  group.add(new THREE.Mesh(body, [mats.front, mats.frame]));

  const back = new THREE.Mesh(roundedPlane(w - 2.2, h - 2.2, r - 1.1), mats.back);
  back.position.z = -d / 2 - 0.02;
  back.rotation.y = Math.PI;
  group.add(back);

  // Camera island and lenses on the back, top left as seen from behind.
  const islandGeo = new THREE.ExtrudeGeometry(roundedRect(26, 28, 7), { depth: 1, bevelEnabled: true, bevelThickness: 0.4, bevelSize: 0.4, bevelSegments: 2, curveSegments: 10 });
  const island = new THREE.Mesh(islandGeo, mats.island);
  island.position.set(w / 2 - 18, h / 2 - 20, -d / 2 - 1.3);
  group.add(island);
  for (const [lx, ly] of [[-5.5, 6], [-5.5, -6], [6.5, 0]]) {
    const ringM = new THREE.Mesh(new THREE.CylinderGeometry(4.6, 4.6, 1.2, 28), mats.ring);
    ringM.rotation.x = Math.PI / 2;
    ringM.position.set(island.position.x + lx, island.position.y + ly, -d / 2 - 2.2);
    group.add(ringM);
    const glass = new THREE.Mesh(new THREE.CircleGeometry(3.7, 28), mats.lens);
    glass.position.set(ringM.position.x, ringM.position.y, -d / 2 - 2.82);
    glass.rotation.y = Math.PI;
    group.add(glass);
  }

  // Keys: power and volume on the right edge.
  for (const [ky, kh] of [[28, 16], [52, 26]]) {
    const key = new THREE.Mesh(new THREE.BoxGeometry(1, kh, 3.2), mats.frame);
    key.position.set(w / 2 + 0.35, ky, 0);
    group.add(key);
  }

  const screenGeo = roundedPlane(SCREEN.w, SCREEN.h, SCREEN.r);
  const screenMat = new THREE.MeshBasicMaterial({ color: 0xffffff, toneMapped: false });
  const screen = new THREE.Mesh(screenGeo, screenMat);
  screen.position.z = d / 2 + 0.15;
  group.add(screen);
  const topMat = new THREE.MeshBasicMaterial({ color: 0xffffff, toneMapped: false, transparent: true, opacity: 0, depthWrite: false });
  const top = new THREE.Mesh(screenGeo, topMat);
  top.position.z = d / 2 + 0.3;
  top.renderOrder = 2;
  group.add(top);

  // Wrapped so the scene can place the phone (outer) and add a vibration offset (inner) separately.
  const outer = new THREE.Group();
  outer.add(group);
  return { group: outer, inner: group, screen, top };
}

/** The browser window for the web schedule: a light frame with the capture inset. */
export function makeWebPanel(mats, aspect) {
  const W = 300, H = W / aspect + 16, r = 9;
  const group = new THREE.Group();
  const frameMat = new THREE.MeshStandardMaterial({ color: 0xf3f1ee, metalness: 0, roughness: 0.5, envMap: mats.frame.envMap });
  const body = new THREE.ExtrudeGeometry(roundedRect(W, H, r), { depth: 3, bevelEnabled: true, bevelThickness: 0.6, bevelSize: 0.6, bevelSegments: 2, curveSegments: 10 });
  body.translate(0, 0, -1.5);
  group.add(new THREE.Mesh(body, frameMat));
  const screenMat = new THREE.MeshBasicMaterial({ color: 0xffffff, toneMapped: false });
  const screen = new THREE.Mesh(roundedPlane(W - 10, (W - 10) / aspect, 4), screenMat);
  screen.position.set(0, -3, 2.15);
  group.add(screen);
  // The window's top strip.
  const bar = new THREE.Mesh(roundedPlane(W - 10, 0.6, 0.29), new THREE.MeshBasicMaterial({ color: 0xe4ded7 }));
  bar.position.set(0, H / 2 - 9, 2.16);
  group.add(bar);
  return { group, screen, size: { w: W, h: H } };
}
