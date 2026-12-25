// Small closed meshes for the tests.
export function box(sx, sy, sz, at = [0, 0, 0]) {
  const v = [[0, 0, 0], [sx, 0, 0], [sx, sy, 0], [0, sy, 0], [0, 0, sz], [sx, 0, sz], [sx, sy, sz], [0, sy, sz]].map((p) => p.map((n, i) => n + at[i]));
  return quads(v, [[0, 3, 2, 1], [4, 5, 6, 7], [0, 1, 5, 4], [1, 2, 6, 5], [2, 3, 7, 6], [3, 0, 4, 7]]);
}
function quads(v, q) { const o = []; for (const [a, b, c, d] of q) for (const i of [a, b, c, a, c, d]) o.push(...v[i]); return new Float32Array(o); }

/** Outline pushed up to a height. The outline runs anticlockwise and is split into fans from its middle strip. */
export function prism(outline, h, tris) {
  const o = [], n = outline.length;
  for (let i = 0; i < n; i++) { const [ax, ay] = outline[i], [bx, by] = outline[(i + 1) % n]; o.push(ax, ay, 0, bx, by, 0, bx, by, h, ax, ay, 0, bx, by, h, ax, ay, h); }
  for (const [a, b, c] of tris) { const A = outline[a], B = outline[b], C = outline[c]; o.push(...A, h, ...B, h, ...C, h, ...A, 0, ...C, 0, ...B, 0); }
  return new Float32Array(o);
}
/** Two squares joined by a thin neck: the shape that breaks corner-moving slicers. */
export function dumbbell(neck, h) {
  const a = 10 - neck / 2, b = 10 + neck / 2;
  const p = [[0, 0], [20, 0], [20, a], [35, a], [35, 0], [55, 0], [55, 20], [35, 20], [35, b], [20, b], [20, 20], [0, 20]];
  return prism(p, h, [[0, 1, 2], [0, 2, 9], [0, 9, 10], [0, 10, 11], [2, 3, 8], [2, 8, 9], [3, 4, 5], [3, 5, 8], [5, 6, 8], [6, 7, 8]]);
}
export function grid(f, nu, nv) {
  const o = [];
  for (let i = 0; i < nu; i++) for (let j = 0; j < nv; j++) {
    const a = f(i / nu, j / nv), b = f((i + 1) / nu, j / nv), c = f((i + 1) / nu, (j + 1) / nv), d = f(i / nu, (j + 1) / nv);
    o.push(...a, ...b, ...c, ...a, ...c, ...d);
  }
  return new Float32Array(o);
}
export const sphere = (r, n = 48) => grid((u, v) => { const a = 2 * Math.PI * u, t = Math.PI * v; return [r * Math.sin(t) * Math.cos(a), r * Math.sin(t) * Math.sin(a), -r * Math.cos(t)]; }, n, n / 2);
export const torus = (R, r, n = 64) => grid((u, v) => { const a = 2 * Math.PI * u, t = 2 * Math.PI * v; return [(R + r * Math.cos(t)) * Math.cos(a), (R + r * Math.cos(t)) * Math.sin(a), r * Math.sin(t)]; }, n, n / 2);
export const join = (...m) => { const o = new Float32Array(m.reduce((s, x) => s + x.length, 0)); let i = 0; for (const x of m) { o.set(x, i); i += x.length; } return o; };
export const flip = (m) => { const o = m.slice(); for (let i = 0; i < o.length; i += 9) for (let k = 0; k < 3; k++) { const t = o[i + 3 + k]; o[i + 3 + k] = o[i + 6 + k]; o[i + 6 + k] = t; } return o; };

export function toStl(m) {
  const n = m.length / 9, b = new ArrayBuffer(84 + n * 50), v = new DataView(b);
  v.setUint32(80, n, true);
  for (let i = 0; i < n; i++) for (let k = 0; k < 9; k++) v.setFloat32(84 + i * 50 + 12 + k * 4, m[i * 9 + k], true);
  return b;
}
export const toTextStl = (m) => { let s = 'solid t\n'; for (let i = 0; i < m.length; i += 9) { s += 'facet normal 0 0 0\nouter loop\n'; for (let k = 0; k < 9; k += 3) s += `vertex ${m[i + k]} ${m[i + k + 1]} ${m[i + k + 2]}\n`; s += 'endloop\nendfacet\n'; } return new TextEncoder().encode(s + 'endsolid t\n').buffer; };
