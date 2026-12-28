// Props for parts that hang in the air, and thickening for parts too thin to survive.
import { Region } from './region.js';

/** Distance in cells from every cell to the nearest marked one. Exact, two passes of parabolas. */
export function distanceTo(mask, cols, rows) {
  const n = Math.max(cols, rows), f = new Float64Array(n), v = new Int32Array(n), z = new Float64Array(n + 1);
  const d = new Float32Array(cols * rows);
  for (let i = 0; i < d.length; i++) d[i] = mask[i] ? 0 : 1e9;
  const line = (start, stride, len) => {
    let any = false;
    for (let q = 0; q < len; q++) { f[q] = d[start + q * stride]; if (f[q] < 1e9) any = true; }
    if (!any) return;
    let k = -1;
    for (let q = 0; q < len; q++) {
      if (f[q] >= 1e9) continue;
      let s = -Infinity;
      while (k >= 0) {
        s = (f[q] + q * q - f[v[k]] - v[k] * v[k]) / (2 * q - 2 * v[k]);
        if (s > z[k]) break;
        k--; s = -Infinity;
      }
      k++; v[k] = q; z[k] = s; z[k + 1] = Infinity;
    }
    for (let q = 0, j = 0; q < len; q++) { while (z[j + 1] < q) j++; d[start + q * stride] = (q - v[j]) ** 2 + f[v[j]]; }
  };
  for (let r = 0; r < rows; r++) line(r * cols, 1, cols);
  for (let c = 0; c < cols; c++) line(c, cols, rows);
  for (let i = 0; i < d.length; i++) d[i] = Math.sqrt(d[i]);
  return d;
}

/** Numbers each separate patch of a mask. Returns how many there are. */
function patches(mask, cols, rows, out) {
  out.fill(0);
  let n = 0;
  const stack = [];
  for (let i = 0; i < mask.length; i++) {
    if (!mask[i] || out[i]) continue;
    out[i] = ++n; stack.push(i);
    while (stack.length) {
      const at = stack.pop(), c = at % cols;
      for (const q of [c > 0 ? at - 1 : -1, c < cols - 1 ? at + 1 : -1, at - cols, at + cols]) if (q >= 0 && q < mask.length && mask[q] && !out[q]) { out[q] = n; stack.push(q); }
    }
  }
  return n;
}

/**
 * Moves every outline out (or in, below zero) by the same small amount. Pegs get fatter and holes get smaller,
 * so a loose joint grips. The model's overall size barely changes.
 */
export function offset(region, by) {
  const { cols, rows, dist, label } = region, solid = new Uint8Array(cols * rows);
  for (let i = 0; i < solid.length; i++) { dist[i] += by; solid[i] = dist[i] > 0 ? 1 : 0; }
  patches(solid, cols, rows, label);
}

/**
 * Makes every thin part of a loaded layer at least `width` mm wide and leaves the rest alone.
 * Thin means a disc that wide doesn't fit there. Those spots get such a disc laid along their middle line.
 * Ordinary corners also fail that test, but only by a little, so short leftovers are skipped.
 */
export function thicken(region, width) {
  const { cols, rows, cell, dist, label } = region, r = width / 2, size = cols * rows;
  const core = new Uint8Array(size), thin = new Uint8Array(size);
  let anyCore = false;
  for (let i = 0; i < size; i++) if (dist[i] >= r) { core[i] = 1; anyCore = true; }
  const toCore = anyCore ? distanceTo(core, cols, rows) : null;
  const hasCore = new Set();
  for (let i = 0; i < size; i++) if (core[i]) hasCore.add(label[i]);
  const beyond = (i) => (toCore && hasCore.has(label[i]) ? toCore[i] * cell - r : Infinity);
  let any = false;
  for (let i = 0; i < size; i++) if (label[i] && beyond(i) > cell * 0.7) { thin[i] = 1; any = true; }
  if (!any) return false;

  const patch = new Int32Array(size), count = patches(thin, cols, rows, patch), reach = new Float32Array(count + 1);
  for (let i = 0; i < size; i++) if (patch[i]) reach[patch[i]] = Math.max(reach[patch[i]], beyond(i));
  const middle = new Uint8Array(size);
  any = false;
  for (let i = 0; i < size; i++) {
    if (!patch[i] || reach[patch[i]] < r * 0.5 + 0.3) continue;
    // Depth climbs steadily towards the middle line and levels off on it.
    const gx = (dist[i + 1] - dist[i - 1]) / (2 * cell), gy = (dist[i + cols] - dist[i - cols]) / (2 * cell);
    if (gx * gx + gy * gy < 0.36) { middle[i] = 1; any = true; }
  }
  if (!any) return false;
  const toMiddle = distanceTo(middle, cols, rows), solid = new Uint8Array(size);
  for (let i = 0; i < size; i++) {
    dist[i] = Math.max(dist[i], r - toMiddle[i] * cell);
    solid[i] = dist[i] > 0 ? 1 : 0;
  }
  patches(solid, cols, rows, label);
  return true;
}

export const SUPPORT = { cell: 0.3, beside: 1, spread: 0.6, gap: 0.3, rest: 0.2, spacing: 2, roof: 0.8, ledge: 1.6, ledgeArea: 12, tall: 10, stout: 1.2, leg: 1.5, tallLeg: 2, reach: 7, foot: 0.6 };

/**
 * Turns a block of props into a table: full width where it touches the part, then narrowing on the way down to slim legs.
 * `top` is what's standing on this layer. Returns what has to stand on the layer below to hold it up.
 * `open` marks spots with a clear drop to the bed, where legs go first so they don't scar the part.
 */
function taper(top, legs, open, tall, cols, rows, cell, step) {
  const size = top.length, away = new Float32Array(size).fill(Infinity), owner = new Int32Array(size), leg = Math.ceil(SUPPORT.tallLeg / cell);
  const reach = SUPPORT.reach / cell, near = [[1, 1], [-1, 1], [cols, 1], [-cols, 1], [cols + 1, Math.SQRT2], [cols - 1, Math.SQRT2], [1 - cols, Math.SQRT2], [-cols - 1, Math.SQRT2]];
  const spread = (from) => { // walking distance to the nearest leg, staying on the props
    let edge = from;
    while (edge.length) {
      const next = [];
      for (const i of edge) for (const [d, w] of near) {
        const q = i + d;
        if (q >= 0 && q < size && top[q] && away[i] + w < away[q] - 1e-4) { away[q] = away[i] + w; owner[q] = owner[i]; next.push(q); }
      }
      edge = next;
    }
  };
  const kept = legs.filter((i) => top[i]);
  kept.forEach((i) => { away[i] = 0; owner[i] = i; });
  spread(kept);
  const lost = [];
  for (let i = 0; i < size; i++) if (top[i] && away[i] > reach) lost.push(i);
  if (lost.length) {
    // New legs start in the roomiest spots, clear of the part where there's a choice.
    const depth = distanceTo(top.map((v) => 1 - v), cols, rows);
    const score = (i) => Math.min(depth[i], leg) + (open[i] ? leg : 0);
    lost.sort((a, b) => score(b) - score(a) || a - b);
    for (const i of lost) if (away[i] > reach) { away[i] = 0; owner[i] = i; kept.push(i); spread([i]); }
  }
  const far = new Map();
  for (let i = 0; i < size; i++) if (top[i] && !(far.get(owner[i]) >= away[i])) far.set(owner[i], away[i]);
  const below = new Uint8Array(size), thick = (tall ? SUPPORT.tallLeg : SUPPORT.leg) / cell;
  for (let i = 0; i < size; i++) if (top[i] && away[i] <= Math.max(thick, far.get(owner[i]) - step)) below[i] = 1;
  return { below, legs: kept };
}

/** Plans the props. Feed it each layer from the bottom up, then ask for the outlines to print. */
export class Supports {
  constructor(box, layerHeight) {
    this.grid = new Region(box, 0, SUPPORT.cell);
    this.h = layerHeight;
    this.masks = [];
  }
  /** region = the layer, or null if it's empty. */
  add(region) {
    const { cols, rows, x0, y0, cell } = this.grid, m = new Uint8Array(cols * rows);
    if (region) for (let r = 0; r < rows; r++) for (let c = 0; c < cols; c++) if (region.inside(x0 + c * cell, y0 + r * cell)) m[r * cols + c] = 1;
    this.masks.push(m);
  }
  plan() {
    const { masks, h } = this, { cols, rows, cell } = this.grid, n = masks.length, size = cols * rows;
    const gap = Math.max(1, Math.ceil(SUPPORT.gap / h - 0.01)), rest = Math.max(1, Math.round(SUPPORT.rest / h)), look = Math.max(1, Math.round(0.6 / h));
    const crowd = (m) => { // drops specks
      const o = new Uint8Array(size);
      for (let r = 1; r < rows - 1; r++) for (let c = 1; c < cols - 1; c++) {
        const i = r * cols + c;
        if (m[i] && m[i - 1] + m[i + 1] + m[i - cols] + m[i + cols] + m[i - cols - 1] + m[i - cols + 1] + m[i + cols - 1] + m[i + cols + 1] >= 3) o[i] = 1;
      }
      return o;
    };
    // Where a layer reaches further out than about 50 degrees past the one a few layers down.
    const need = masks.map((m, i) => {
      if (i === 0) return null;
      const k = Math.min(i, look), under = distanceTo(masks[i - k], cols, rows), far = (k * h * 1.2) / cell + 0.5;
      let o = new Uint8Array(size), any = false;
      for (let q = 0; q < size; q++) if (m[q] && under[q] > far) { o[q] = 1; any = true; }
      if (!any) return null;
      o = crowd(o);
      const below = masks[i - 1]; // only the underside itself, not the layers stacked on it
      for (let q = 0; q < size; q++) if (below[q]) o[q] = 0;
      // A small ledge holds itself up, and a prop for one does more harm than good: the first chess piece
      // got a post 40 mm tall and 1.5 mm wide. Props are for what sticks well out or starts in mid-air.
      const patch = new Int32Array(size), count = patches(o, cols, rows, patch), out = new Float32Array(count + 1), area = new Float32Array(count + 1);
      for (let q = 0; q < size; q++) if (patch[q]) { area[patch[q]] += cell * cell; out[patch[q]] = Math.max(out[patch[q]], under[q] * cell); }
      const thin = new Uint8Array(size);
      for (let q = 0; q < size; q++) {
        const p = patch[q];
        if (p && out[p] <= SUPPORT.ledge && area[p] < SUPPORT.ledgeArea) o[q] = 0;
        else if (p && area[p] < 6 && i * h > SUPPORT.tall) thin[q] = 1; // a tall prop needs some width to stand
      }
      if (!o.includes(1)) return null;
      const d = distanceTo(o, cols, rows), t = thin.includes(1) ? distanceTo(thin, cols, rows) : null;
      for (let q = 0; q < size; q++) o[q] = d[q] * cell <= SUPPORT.spread + 1e-6 || (t && t[q] * cell <= SUPPORT.stout) ? 1 : 0;
      return o;
    });
    this.props = new Array(n).fill(null);
    let column = new Uint8Array(size), live = false, legs = [];
    const floor = new Int32Array(size).fill(-1), below = (q, j) => { let k = Math.min(floor[q], j - 1); while (k >= 0 && !masks[k][q]) k--; return k; };
    for (let j = 0; j < n; j++) for (let q = 0; q < size; q++) if (masks[j][q]) floor[q] = j;
    for (let j = n - 1; j >= 0; j--) {
      const from = need[j + 1 + gap];
      if (from) { live = true; for (let q = 0; q < size; q++) column[q] |= from[q]; }
      if (!live) continue;
      const m = masks[j], beside = distanceTo(m, cols, rows), p = new Uint8Array(size);
      for (let q = 0; q < size; q++) {
        if (m[q]) column[q] = 0;
        if (!column[q] || beside[q] * cell <= SUPPORT.beside) continue;
        let onTop = false; // resting on, or right under, the part
        for (let g = 1; g <= rest && j - g >= 0; g++) if (masks[j - g][q]) onTop = true;
        for (let g = 1; g <= gap && j + g < n; g++) if (masks[j + g][q]) onTop = true; // leave the gap that lets it snap off
        if (!onTop) p[q] = 1;
      }
      if (j * h < 0.8) { // a foot, so slim legs don't tip
        const d = distanceTo(p, cols, rows);
        for (let q = 0; q < size; q++) if (!m[q] && d[q] * cell <= SUPPORT.foot && beside[q] * cell > SUPPORT.beside) p[q] = 1;
      }
      // Slivers under about 1.2 mm wide fall over, so only keep what a small disc fits into.
      let clean = crowd(p);
      if (clean.includes(1)) {
        const edge = distanceTo(clean.map((c) => 1 - c), cols, rows), core = new Uint8Array(size);
        for (let q = 0; q < size; q++) if (edge[q] > 1.9) core[q] = 1;
        const near = distanceTo(core, cols, rows);
        clean = clean.map((c, q) => (c && near[q] <= 2.01 ? 1 : 0));
      }
      this.props[j] = clean.includes(1) ? clean : null;
      if (j > 0 && column.includes(1)) {
        const open = new Uint8Array(size);
        for (let q = 0; q < size; q++) if (column[q]) { floor[q] = below(q, j); if (floor[q] < 0) open[q] = 1; }
        ({ below: column, legs } = taper(column, legs, open, j * h > SUPPORT.tall, cols, rows, cell, h / cell));
      }
    }
    this.masks = null;
    return this.props.some(Boolean);
  }
  /** Outline of the props on a layer, and of the part of it that needs a closed roof. */
  layer(j) {
    const p = this.props[j];
    if (!p) return null;
    const a = this.props[j + 1], b = this.props[j + 2], roof = new Uint8Array(p.length);
    for (let q = 0; q < p.length; q++) roof[q] = p[q] && !(a?.[q] && b?.[q]) ? 1 : 0;
    const edge = this.#outline(p);
    return edge.length ? { edge, roof: this.#outline(roof) } : null;
  }
  #outline(mask) {
    const g = this.grid, { cols, rows } = g;
    g.dist.fill(-0.5);
    for (let r = 1; r < rows - 1; r++) for (let c = 1; c < cols - 1; c++) {
      let s = 0;
      for (let a = -1; a <= 1; a++) for (let b = -1; b <= 1; b++) s += mask[(r + a) * cols + c + b];
      g.dist[r * cols + c] = s / 9 - 0.5;
    }
    return g.loopsAt(0);
  }
}

/** Loops as the flat edge list that Region.load reads. */
export const asEdges = (loops) => loops.flatMap((l) => l.flatMap((p, i) => { const q = l[(i + 1) % l.length]; return [p[0], p[1], q[0], q[1]]; }));
