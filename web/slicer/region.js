// One layer's outline, held as a distance map.
//
// The Android slicer moves each corner of the outline inward to make walls. That fails when a shape has
// a thin neck: the moved outline crosses itself and the walls are dropped. Here every point on a fine
// grid knows how deep inside the part it is, and a wall is simply the line at one depth. Necks, holes,
// overlapping bodies and small gaps in the mesh all come out as clean closed loops.

const CELL = 0.15;
const BIG = 1e6;

/** Cuts the mesh at every layer in one pass. Returns per layer a flat array x0,y0,x1,y1 (solid on the left). */
export function cutMesh(tris, zs) {
  const layers = zs.map(() => []);
  const n = zs.length;
  for (let i = 0; i < tris.length; i += 9) {
    const z0 = tris[i + 2], z1 = tris[i + 5], z2 = tris[i + 8];
    const lo = Math.min(z0, z1, z2), hi = Math.max(z0, z1, z2);
    if (hi === lo) continue;
    // First layer plane at or above lo.
    let a = 0, b = n;
    while (a < b) { const m = (a + b) >> 1; if (zs[m] < lo) a = m + 1; else b = m; }
    for (let k = a; k < n && zs[k] <= hi; k++) cutTriangle(tris, i, zs[k], layers[k]);
  }
  return layers;
}

function cutTriangle(t, i, z, out) {
  let ux = 0, uy = 0, dx = 0, dy = 0, found = 0;
  for (let e = 0; e < 3; e++) {
    let p = i + e * 3, q = i + ((e + 1) % 3) * 3;
    const above = t[p + 2] > z;
    if (above === t[q + 2] > z) continue;
    // Two triangles share this edge. Always working it out from the lower end gives both the same point to the last digit.
    // A tiny mismatch there once left a row open, and the printer drew a solid bar straight across a ring.
    if (above) { const swap = p; p = q; q = swap; }
    const k = (z - t[p + 2]) / (t[q + 2] - t[p + 2]);
    const x = t[p] + (t[q] - t[p]) * k, y = t[p + 1] + (t[q + 1] - t[p + 1]) * k;
    if (above) { dx = x; dy = y; } else { ux = x; uy = y; }
    found++;
  }
  // From the edge going down to the edge going up keeps the solid on the left.
  if (found === 2 && (dx !== ux || dy !== uy)) out.push(dx, dy, ux, uy);
}

/**
 * Joins up an outline that a hole in the mesh has left open. Every point should have as many lines leaving as arriving.
 * Where one doesn't, a line is missing, so each loose end is tied to the closest loose start.
 * Left open, a row could lose one side of one part and the other side of another, and fill straight across between them.
 */
export function closeGaps(segs) {
  const points = new Map(), key = (x, y) => Math.round(x * 1e4) * 8388608 + Math.round(y * 1e4);
  const count = (x, y, d) => { const k = key(x, y), p = points.get(k); if (p) p[2] += d; else points.set(k, [x, y, d]); };
  for (let i = 0; i < segs.length; i += 4) { count(segs[i], segs[i + 1], 1); count(segs[i + 2], segs[i + 3], -1); }
  const starts = [], ends = [];
  for (const [x, y, d] of points.values()) for (let n = Math.abs(d); n > 0; n--) (d > 0 ? starts : ends).push([x, y]);
  if (!ends.length) return segs;
  const pairs = [];
  ends.forEach((e, i) => starts.forEach((b, j) => pairs.push([(e[0] - b[0]) ** 2 + (e[1] - b[1]) ** 2, i, j])));
  pairs.sort((a, b) => a[0] - b[0]);
  const out = Array.from(segs), usedEnd = new Set(), usedStart = new Set();
  for (const [, i, j] of pairs) {
    if (usedEnd.has(i) || usedStart.has(j)) continue;
    usedEnd.add(i); usedStart.add(j);
    out.push(ends[i][0], ends[i][1], starts[j][0], starts[j][1]);
  }
  return out;
}

export class Region {
  /** box = part's XY limits. maxDepth = deepest wall line that will be asked for. */
  constructor(box, maxDepth, cell = CELL) {
    this.cell = cell;
    this.x0 = box.minX - cell * 3;
    this.y0 = box.minY - cell * 3;
    this.cols = Math.ceil((box.maxX - box.minX) / cell) + 7;
    this.rows = Math.ceil((box.maxY - box.minY) / cell) + 7;
    this.band = maxDepth + cell * 2;
    this.dist = new Float32Array(this.cols * this.rows);
    this.label = new Int32Array(this.cols * this.rows);
  }

  /** Loads one layer. Returns false when the layer has nothing solid in it. */
  load(cut) {
    const segs = closeGaps(cut);
    const { cols, rows, x0, y0, cell, dist, label } = this;
    dist.fill(BIG);
    label.fill(0);
    const crossings = Array.from({ length: rows }, () => []);
    for (let i = 0; i < segs.length; i += 4) {
      const ax = segs[i], ay = segs[i + 1], bx = segs[i + 2], by = segs[i + 3];
      if (ay === by) continue;
      const up = by > ay;
      const lo = up ? ay : by, hi = up ? by : ay;
      const r0 = Math.max(0, Math.ceil((lo - y0) / cell)), r1 = Math.min(rows - 1, Math.floor((hi - y0) / cell));
      for (let r = r0; r <= r1; r++) {
        const y = y0 + r * cell;
        if (ay > y === by > y) continue;
        // Solid is on the left, so an edge going down enters the part when read left to right.
        crossings[r].push([ax + ((y - ay) * (bx - ax)) / (by - ay), up ? -1 : 1]);
      }
    }
    // Mark what's inside, row by row.
    const parent = [0], fill = new Uint8Array(cols * rows);
    const find = (a) => { while (parent[a] !== a) a = parent[a] = parent[parent[a]]; return a; };
    let overlapping = false, solid = 0;
    for (let r = 0; r < rows; r++) {
      const cs = crossings[r];
      if (cs.length < 2) continue;
      cs.sort((p, q) => p[0] - q[0]);
      let wind = 0;
      const total = cs.reduce((s, c) => s + c[1], 0);
      if (total !== 0) { // A hole in the mesh would flood this row. Reuse the row before instead.
        if (r > 0) fill.copyWithin(r * cols, (r - 1) * cols, r * cols);
        continue;
      }
      for (let k = 0; k + 1 < cs.length; k++) {
        wind += cs[k][1];
        if (Math.abs(wind) > 1) overlapping = true;
        if (wind === 0) continue;
        const c0 = Math.max(0, Math.ceil((cs[k][0] - x0) / cell));
        const c1 = Math.min(cols - 1, Math.floor((cs[k + 1][0] - x0) / cell));
        if (c1 >= c0) fill.fill(1, r * cols + c0, r * cols + c1 + 1);
      }
    }
    // A long run only one row deep is a fault in the mesh, not part of the model: at 0.15 mm it's too thin to print. Same for a gap.
    const was = fill.slice(), stray = Math.ceil(2 / cell);
    for (let r = 1; r + 1 < rows; r++) {
      for (let c = 0, run = 0; c <= cols; c++) {
        const at = r * cols + c, odd = c < cols && was[at] !== was[at - cols] && was[at] !== was[at + cols];
        if (odd && (!run || was[at] === was[at - 1])) { run++; continue; }
        if (run >= stray) for (let k = 1; k <= run; k++) fill[at - k] ^= 1;
        run = odd ? 1 : 0;
      }
    }
    // Join cells that touch, so each separate island gets one number.
    for (let r = 0; r < rows; r++) for (let c = 0; c < cols; c++) {
      const at = r * cols + c;
      if (!fill[at]) continue;
      const left = c > 0 ? label[at - 1] : 0, up = r > 0 ? label[at - cols] : 0;
      let id = left ? find(left) : 0;
      if (up) id = id ? join(id, up) : find(up);
      if (!id) { id = parent.length; parent.push(id); }
      label[at] = id;
      solid++;
    }
    function join(a, b) { a = find(a); b = find(b); if (a === b) return a; const m = Math.min(a, b); parent[Math.max(a, b)] = m; return m; }
    if (!solid) return false;
    for (let i = 0; i < label.length; i++) if (label[i]) label[i] = find(label[i]);

    // Distance to the outline, worked out only near it.
    for (let i = 0; i < segs.length; i += 4) {
      if (overlapping) this.#stampOuterOnly(segs[i], segs[i + 1], segs[i + 2], segs[i + 3]);
      else this.#stamp(segs[i], segs[i + 1], segs[i + 2], segs[i + 3]);
    }
    for (let i = 0; i < dist.length; i++) dist[i] = label[i] ? Math.sqrt(dist[i]) : -Math.sqrt(dist[i]);
    return true;
  }

  inside(x, y) {
    const c = Math.round((x - this.x0) / this.cell), r = Math.round((y - this.y0) / this.cell);
    return c >= 0 && r >= 0 && c < this.cols && r < this.rows && this.label[r * this.cols + c] !== 0;
  }

  // Where two bodies overlap, the lines buried inside the joined shape are not real edges.
  #stampOuterOnly(ax, ay, bx, by) {
    const len = Math.hypot(bx - ax, by - ay);
    const n = Math.max(1, Math.ceil(len / 0.4));
    const nx = (-(by - ay) / len) * 0.22, ny = ((bx - ax) / len) * 0.22;
    for (let k = 0; k < n; k++) {
      const m = (k + 0.5) / n, mx = ax + (bx - ax) * m, my = ay + (by - ay) * m;
      if (this.inside(mx + nx, my + ny) && this.inside(mx - nx, my - ny)) continue;
      const a = k / n, b = (k + 1) / n;
      this.#stamp(ax + (bx - ax) * a, ay + (by - ay) * a, ax + (bx - ax) * b, ay + (by - ay) * b);
    }
  }

  #stamp(ax, ay, bx, by) {
    const { cols, rows, x0, y0, cell, dist, band } = this;
    const dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
    const r0 = Math.max(0, Math.floor((Math.min(ay, by) - band - y0) / cell));
    const r1 = Math.min(rows - 1, Math.ceil((Math.max(ay, by) + band - y0) / cell));
    const cLo = Math.max(0, Math.floor((Math.min(ax, bx) - band - x0) / cell));
    const cHi = Math.min(cols - 1, Math.ceil((Math.max(ax, bx) + band - x0) / cell));
    const len = Math.sqrt(l2);
    for (let r = r0; r <= r1; r++) {
      const y = y0 + r * cell;
      let c0 = cLo, c1 = cHi;
      if (Math.abs(dy) > 1e-9 && len > band) { // Long slanted edge: only visit cells near the line.
        const xm = ax + ((y - ay) * dx) / dy, reach = (band * len) / Math.abs(dy);
        c0 = Math.max(c0, Math.floor((xm - reach - x0) / cell));
        c1 = Math.min(c1, Math.ceil((xm + reach - x0) / cell));
      }
      for (let c = c0; c <= c1; c++) {
        const x = x0 + c * cell;
        let t = ((x - ax) * dx + (y - ay) * dy) / l2;
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        const ex = x - ax - dx * t, ey = y - ay - dy * t, d = ex * ex + ey * ey;
        const at = r * cols + c;
        if (d < dist[at]) dist[at] = d;
      }
    }
  }

  // Walks a loop in short steps and measures the wall there: [x, y, half its thickness, inward direction].
  #measure(loop, depth, far) {
    const { cols, dist, x0, y0, cell } = this;
    const at = (x, y) => { // depth between grid points
      const u = (x - x0) / cell, v = (y - y0) / cell, c = Math.floor(u), r = Math.floor(v), a = u - c, b = v - r, i = r * cols + c;
      return (dist[i] * (1 - a) + dist[i + 1] * a) * (1 - b) + (dist[i + cols] * (1 - a) + dist[i + cols + 1] * a) * b;
    };
    const n = loop.length, pts = [];
    for (let i = 0; i < n; i++) {
      const [ax, ay] = loop[i], [bx, by] = loop[(i + 1) % n], len = Math.hypot(bx - ax, by - ay) || 1, k = Math.max(1, Math.ceil(len / 0.8));
      const nx = -(by - ay) / len, ny = (bx - ax) / len;
      for (let q = 0; q < k; q++) {
        const x = ax + ((bx - ax) * q) / k, y = ay + ((by - ay) * q) / k;
        let d = 0.05; // straight across until it's as shallow as here again
        while (d < (far - depth) * 2 + 0.1 && at(x + nx * d, y + ny * d) >= depth) d += 0.025;
        pts.push([x, y, depth + d / 2, nx, ny]);
      }
    }
    pts.push(pts[0]);
    return pts;
  }

  /**
   * Thin walls: where the lines from both sides leave a slot between them that's too narrow for two more lines.
   * Returns paths of [x, y, width], one along each side of the slot, that fill it and tie the two sides together.
   * from = depth the lines already cover, to = half-thickness at which other lines take over.
   */
  slots(from, to) {
    const out = [], least = 0.05;
    for (const loop of this.loopsAt(from + least)) {
      collect(out, loop.island, this.#measure(loop, from + least, to), ([x, y, half, nx, ny]) => {
        if (half >= to) return null;
        const wide = half - from, shift = wide / 2 - least; // sit in the middle of this side's share
        return [x + nx * shift, y + ny * shift, wide];
      });
    }
    return out;
  }

  /** Areas to fill, without islands that are too thin all over for a fill line. */
  fillAreas(depth, least) {
    const loops = this.loopsAt(depth), thick = new Set(loops.filter((l) => this.#measure(l, depth, least).some((p) => p[2] >= least)).map((l) => l.island));
    return loops.filter((l) => thick.has(l.island));
  }

  /** Inner wall lines, left out where the wall is thinner than `least` so two of them can't land on each other. */
  innerWall(depth, least, width) {
    const loops = [], parts = [];
    for (const loop of this.loopsAt(depth)) {
      const pts = this.#measure(loop, depth, least);
      if (pts.every((p) => p[2] >= least)) loops.push(loop);
      else collect(parts, loop.island, pts, ([x, y, half]) => (half >= least ? [x, y, width] : null));
    }
    return { loops, parts };
  }

  /** Closed loops at the given depth inside the part. Outer loops run anticlockwise, holes clockwise. */
  loopsAt(depth) {
    const { cols, rows, x0, y0, cell, dist, label } = this;
    const next = new Map(); // edge id -> [edge id, x, y]
    const H = (r, c) => (r * cols + c) * 2, V = (r, c) => (r * cols + c) * 2 + 1;
    const px = new Map();
    const cut = (id, xa, ya, va, xb, yb, vb) => {
      if (!px.has(id)) { const k = va / (va - vb); px.set(id, [xa + (xb - xa) * k, ya + (yb - ya) * k]); }
      return id;
    };
    for (let r = 0; r + 1 < rows; r++) {
      let at = r * cols;
      for (let c = 0; c + 1 < cols; c++, at++) {
        const a = dist[at] - depth, b = dist[at + 1] - depth, d = dist[at + cols] - depth, e = dist[at + cols + 1] - depth;
        const code = (a > 0 ? 1 : 0) | (b > 0 ? 2 : 0) | (e > 0 ? 4 : 0) | (d > 0 ? 8 : 0);
        if (code === 0 || code === 15) continue;
        const x = x0 + c * cell, y = y0 + r * cell, X = x + cell, Y = y + cell;
        const bot = () => cut(H(r, c), x, y, a, X, y, b), top = () => cut(H(r + 1, c), x, Y, d, X, Y, e);
        const lef = () => cut(V(r, c), x, y, a, x, Y, d), rig = () => cut(V(r, c + 1), X, y, b, X, Y, e);
        const link = (p, q) => next.set(p, q); // solid on the left
        switch (code) {
          case 1: link(bot(), lef()); break;
          case 2: link(rig(), bot()); break;
          case 3: link(rig(), lef()); break;
          case 4: link(top(), rig()); break;
          case 6: link(top(), bot()); break;
          case 7: link(top(), lef()); break;
          case 8: link(lef(), top()); break;
          case 9: link(bot(), top()); break;
          case 11: link(rig(), top()); break;
          case 12: link(lef(), rig()); break;
          case 13: link(bot(), rig()); break;
          case 14: link(lef(), bot()); break;
          case 5: if (a + b + d + e > 0) { link(bot(), rig()); link(top(), lef()); } else { link(bot(), lef()); link(top(), rig()); } break;
          case 10: if (a + b + d + e > 0) { link(lef(), bot()); link(rig(), top()); } else { link(rig(), bot()); link(lef(), top()); } break;
        }
      }
    }
    const loops = [];
    while (next.size) {
      const start = next.keys().next().value;
      const pts = [];
      let id = start;
      while (next.has(id)) { pts.push(px.get(id)); const n = next.get(id); next.delete(id); id = n; }
      if (id !== start || pts.length < 3) continue;
      const s = simplify(pts, 0.012);
      if (s.length < 3 || perimeter(s) < 0.8) continue;
      s.island = this.#islandNear(s[0][0], s[0][1], label);
      loops.push(s);
    }
    return loops;
  }

  #islandNear(x, y, label) {
    const c = Math.floor((x - this.x0) / this.cell), r = Math.floor((y - this.y0) / this.cell);
    for (let dr = 0; dr <= 1; dr++) for (let dc = 0; dc <= 1; dc++) {
      const v = label[(r + dr) * this.cols + c + dc];
      if (v) return v;
    }
    return 0;
  }
}

export function signedArea(loop) {
  let a = 0;
  for (let i = 0, n = loop.length; i < n; i++) { const p = loop[i], q = loop[(i + 1) % n]; a += p[0] * q[1] - q[0] * p[1]; }
  return a / 2;
}

export function perimeter(loop) {
  let s = 0;
  for (let i = 0, n = loop.length; i < n; i++) { const p = loop[i], q = loop[(i + 1) % n]; s += Math.hypot(q[0] - p[0], q[1] - p[1]); }
  return s;
}

/** Drops points that sit within tol mm of a straight line (Douglas-Peucker on a closed loop). */
// Keeps the stretches of a loop that `want` returns a point for.
function collect(out, island, pts, want) {
  let run = [];
  const end = () => { if (run.length > 1) out.push(Object.assign(run, { island })); run = []; };
  for (const p of pts) { const q = want(p); if (q) run.push(q); else end(); }
  end();
}

export function simplify(pts, tol) {
  const n = pts.length;
  if (n < 5) return pts;
  let far = 0, best = -1;
  for (let i = 1; i < n; i++) { const d = (pts[i][0] - pts[0][0]) ** 2 + (pts[i][1] - pts[0][1]) ** 2; if (d > best) { best = d; far = i; } }
  const keep = new Uint8Array(n + 1);
  keep[0] = keep[far] = keep[n] = 1;
  const P = (i) => pts[i % n];
  const stack = [[0, far], [far, n]];
  while (stack.length) {
    const [a, b] = stack.pop();
    if (b - a < 2) continue;
    const [ax, ay] = P(a), [bx, by] = P(b), dx = bx - ax, dy = by - ay, l = Math.hypot(dx, dy);
    let m = -1, md = tol;
    for (let i = a + 1; i < b; i++) {
      const [x, y] = pts[i];
      const d = l < 1e-9 ? Math.hypot(x - ax, y - ay) : Math.abs((x - ax) * dy - (y - ay) * dx) / l;
      if (d > md) { md = d; m = i; }
    }
    if (m > 0) { keep[m] = 1; stack.push([a, m], [m, b]); }
  }
  return pts.filter((_, i) => keep[i]);
}

/** Parallel lines clipped to the loops. Returns [line number, x0, y0, x1, y1]. Lines stay put from layer to layer. */
export function scanlines(loops, spacing, angleDeg) {
  const t = (angleDeg * Math.PI) / 180, c = Math.cos(t), s = Math.sin(t);
  const rows = new Map();
  for (const l of loops) for (let i = 0, n = l.length; i < n; i++) {
    const p = l[i], q = l[(i + 1) % n];
    const ax = p[0] * c + p[1] * s, ay = -p[0] * s + p[1] * c, bx = q[0] * c + q[1] * s, by = -q[0] * s + q[1] * c;
    const k0 = Math.ceil(Math.min(ay, by) / spacing), k1 = Math.floor(Math.max(ay, by) / spacing);
    for (let k = k0; k <= k1; k++) {
      const y = k * spacing;
      if (ay > y === by > y) continue;
      if (!rows.has(k)) rows.set(k, []);
      rows.get(k).push(ax + ((y - ay) * (bx - ax)) / (by - ay));
    }
  }
  const out = [];
  for (const k of [...rows.keys()].sort((a, b) => a - b)) {
    const xs = rows.get(k).sort((a, b) => a - b), y = k * spacing;
    for (let i = 0; i + 1 < xs.length; i += 2) {
      if (xs[i + 1] - xs[i] < 0.2) continue;
      out.push([k, xs[i] * c - y * s, xs[i] * s + y * c, xs[i + 1] * c - y * s, xs[i + 1] * s + y * c]);
    }
  }
  return out;
}

/** Coarse solid/empty map of a layer, used to find which parts are a top or bottom skin. */
export class SkinGrid {
  constructor(box) {
    this.cell = 0.45;
    this.x0 = box.minX; this.y0 = box.minY;
    this.cols = Math.ceil((box.maxX - box.minX) / this.cell) + 1;
    this.rows = Math.ceil((box.maxY - box.minY) / this.cell) + 1;
  }
  from(region) {
    const out = new Uint8Array(this.cols * this.rows);
    for (let r = 0; r < this.rows; r++) for (let c = 0; c < this.cols; c++) {
      if (region.inside(this.x0 + (c + 0.5) * this.cell, this.y0 + (r + 0.5) * this.cell)) out[r * this.cols + c] = 1;
    }
    return out;
  }
  /**
   * Marks the narrow islands: ball necks, pegs, claws and ears. Returns the marks and one point and width for each,
   * or null when there are none.
   */
  narrow(region, area) {
    const { cols, rows, label, cell, x0, y0 } = region, seen = new Map();
    for (let i = 0; i < label.length; i++) if (label[i]) {
      const e = seen.get(label[i]) ?? { n: 0, c: 0, r: 0 };
      e.n++; e.c += i % cols; e.r += Math.floor(i / cols);
      seen.set(label[i], e);
    }
    const list = [];
    for (const [id, e] of seen) if (e.n * cell * cell > area) seen.delete(id); else list.push({ x: x0 + (e.c / e.n) * cell, y: y0 + (e.r / e.n) * cell, wide: 2 * Math.sqrt((e.n * cell * cell) / Math.PI) });
    if (!list.length) return null;
    const mask = new Uint8Array(this.cols * this.rows);
    for (let r = 0; r < this.rows; r++) for (let c = 0; c < this.cols; c++) {
      const u = Math.round((this.x0 + (c + 0.5) * this.cell - x0) / cell), v = Math.round((this.y0 + (r + 0.5) * this.cell - y0) / cell);
      if (u >= 0 && v >= 0 && u < cols && v < rows && seen.has(label[v * cols + u])) mask[r * this.cols + c] = 1;
    }
    return { mask, list };
  }
  at(x, y) {
    const c = Math.floor((x - this.x0) / this.cell), r = Math.floor((y - this.y0) / this.cell);
    return c < 0 || r < 0 || c >= this.cols || r >= this.rows ? -1 : r * this.cols + c;
  }
}
