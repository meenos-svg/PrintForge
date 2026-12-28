import { Region, SkinGrid, cutMesh, scanlines, signedArea } from './region.js';
import { Writer, audit, num } from './gcode.js';
import { K10, RAFT, RAFT_REACH, cleanSettings } from './printers.js';
import { Supports, SUPPORT, asEdges, distanceTo, offset, thicken } from './support.js';
import { boundsOf } from './stl.js';

/** Something the person can fix, worded for them. */
export class SliceError extends Error {}

export const KIND = { OUTER: 0, INNER: 1, SPARSE: 2, SOLID: 3, RAFT: 4, SUPPORT: 5 };

/** The biggest part that fits, and how close to the edges it can go. */
export function room(printer, raft, spread = 0) {
  const more = (raft ? RAFT_REACH : 0) + spread, side = printer.edgeMargin + more, front = printer.minPartY + more;
  return { side, front, x: printer.bedX - 2 * side, y: printer.bedY - front - side, z: printer.maxHeight - (raft ? raftHeight(printer) : 0) };
}
const raftHeight = (printer) => RAFT[RAFT.length - 1].z + printer.raftGap;

/** How far supports and thickening can reach past the model itself. */
export const spreadOf = (s) => (s.supports ? SUPPORT.spread + SUPPORT.foot : 0) + (s.thicken ? s.thicken / 2 : 0) + Math.max(0, (s.fit ?? 0) / 2);

/**
 * Necks, pegs and claws are weak where layers meet, and a ball once tore off with the thin skin it stood on.
 * So anything narrower than `area` prints solid, and stays solid for `root` mm into whatever it's attached to.
 */
const NECK = { area: 65, root: 5, around: 0.8, weak: 7, step: 1 };

/** Checks that need no slicing, so the page can show them straight away. */
export function checkFit(b, printer = K10, raft = printer.defaults.raft, spread = 0) {
  const [w, d, h] = b.size;
  const r = room(printer, raft, spread), m = r.side;
  const why = raft ? ' with its raft' : '';
  if (w > r.x || d > r.y) return `Too big: ${w.toFixed(0)} × ${d.toFixed(0)} mm. The most that fits${why} is ${Math.floor(r.x)} × ${Math.floor(r.y)} mm. Make it smaller or turn it.`;
  if (h > r.z) return `Too tall: ${h.toFixed(0)} mm. The most that fits${why} is ${Math.floor(r.z)} mm.`;
  if (h < 0.2 || w < 1 || d < 1) return 'Too small to print. Make it bigger.';
  if (b.min[0] < m - 0.01 || b.max[0] > printer.bedX - m + 0.01 || b.max[1] > printer.bedY - m + 0.01) return `${raft ? 'Part of it, or its raft,' : 'Part of it'} hangs off the bed. Move it back on.`;
  if (b.min[1] < r.front - 0.01) return printer.minPartY > printer.edgeMargin ? 'Too close to the front. The printer draws its two starting lines there.' : 'Too close to the front. Move it back.';
  return null;
}

/** Things that slice fine but may print badly. */
export function advise(tris, s = {}) {
  const b = boundsOf(tris);
  let overhang = 0, touching = 0;
  for (let i = 0; i < tris.length; i += 9) {
    const ux = tris[i + 3] - tris[i], uy = tris[i + 4] - tris[i + 1], uz = tris[i + 5] - tris[i + 2];
    const vx = tris[i + 6] - tris[i], vy = tris[i + 7] - tris[i + 1], vz = tris[i + 8] - tris[i + 2];
    const nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
    const l = Math.hypot(nx, ny, nz);
    if (!l || nz / l > -0.8) continue; // steeper than about 53 degrees from upright is hard to print in air
    const flat = -nz / 2, zMax = Math.max(tris[i + 2], tris[i + 5], tris[i + 8]);
    if (zMax < b.min[2] + 0.15) touching += flat; else overhang += flat;
  }
  const out = [];
  if (overhang > 25 && !s.supports) out.push('Parts of this hang in the air and may droop. Turn on Add supports, unless the model says it needs none.');
  if (touching < 30) out.push('Only a tiny bit touches the bed, so it could come loose. Try turning it so a flat side is down.');
  return out;
}

/**
 * Turns a placed mesh into G-code.
 * tris: 9 numbers per triangle, in bed millimetres with 0,0 at the front left corner.
 */
export function slice(tris, input = {}, { name = 'model', printer = K10, onProgress = () => {} } = {}) {
  const s = cleanSettings(input, printer);
  const b = boundsOf(tris);
  const misfit = checkFit(b, printer, s.raft, spreadOf(s));
  if (misfit) throw new SliceError(misfit);
  const height = b.max[2] - b.min[2];
  const h = s.layerHeight;
  // On a raft the first layer needn't squash onto the bed, so it's an ordinary one.
  const h0 = s.raft ? h : s.firstLayerHeight, lift = s.raft ? raftHeight(printer) : 0;
  const count = 1 + Math.max(0, Math.ceil((height - h0) / h - 0.5 - 1e-6));
  const top = (i) => h0 + i * h;
  const planes = Array.from({ length: count }, (_, i) => b.min[2] + Math.min(i === 0 ? h0 / 2 : top(i) - h / 2, height - 0.001));
  const cuts = cutMesh(tris, planes);

  const filamentArea = Math.PI * (printer.filamentDiameter / 2) ** 2;
  // A squashed line has round sides. Lines sit slightly closer than their width so the rounds overlap
  // and a solid area really is solid.
  const line = (w, lh) => ({ w, lh, step: w - lh * (1 - Math.PI / 4), perMm: ((w - lh) * lh + (Math.PI * lh * lh) / 4) / filamentArea * s.flow });
  const firstLine = line(s.firstLineWidth, h0), midLine = line(s.lineWidth, h);

  const grow = s.thicken / 2 + Math.max(0, s.fit / 2);
  const box = { minX: b.min[0] - grow, maxX: b.max[0] + grow, minY: b.min[1] - grow, maxY: b.max[1] + grow };
  const deepest = firstLine.w / 2 + s.walls * firstLine.step + firstLine.w / 4;
  const region = new Region(box, Math.max(deepest, grow));
  const load = (segs) => { if (!region.load(segs)) return false; if (s.fit) offset(region, s.fit / 2); if (s.thicken) thicken(region, s.thicken); return true; };
  const skin = new SkinGrid(box);

  // Supports are planned from the top down, so every layer gets looked at once before any printing.
  let props = null;
  if (s.supports) {
    props = new Supports(box, h);
    cuts.forEach((c, i) => { props.add(load(c) ? region : null); if (i % 5 === 0) onProgress((i / count) * 0.3); });
    if (!props.plan()) props = null;
  }
  let footprint = null;
  if (s.raft) {
    footprint = (s.thicken || s.fit) && load(cuts[0]) ? asEdges(region.loopsAt(0)) : cuts[0].slice();
    const feet = props?.layer(0);
    if (feet) footprint = footprint.concat(asEdges(feet.edge));
  }

  // Skins need the layers above and below, so work out outlines a few layers ahead of the printing.
  const solid = new Array(count), plans = new Array(count), necks = new Array(count).fill(null), root = Math.round(NECK.root / h);
  const plan = (i) => {
    if (i >= count || plans[i] !== undefined) return;
    const l = i === 0 ? firstLine : midLine;
    if (!load(cuts[i])) { plans[i] = null; solid[i] = new Uint8Array(skin.cols * skin.rows); cuts[i] = null; return; }
    solid[i] = skin.from(region);
    necks[i] = skin.narrow(region, NECK.area);
    // Inner walls and fill stop where the wall gets too thin for them. The slot that leaves is filled to fit.
    // A 1.2 mm ring printed without this had a gap down the middle and peeled into two.
    const fillFrom = l.w / 2 + (s.walls - 0.5) * l.step + l.w / 4, edge = (k) => l.w / 2 + (k + 0.5) * l.step;
    const walls = [], slots = [], fill = region.fillAreas(fillFrom, fillFrom + 0.25);
    for (let k = 0; k < s.walls; k++) {
      if (k === 0) walls.push(region.loopsAt(l.w / 2));
      else { const { loops, parts } = region.innerWall(l.w / 2 + k * l.step, edge(k), l.step); walls.push(loops); slots.push(...parts); }
      slots.push(...region.slots(edge(k), k + 1 < s.walls ? edge(k + 1) : fillFrom + 0.25));
    }
    plans[i] = { walls, slots, fill };
    cuts[i] = null;
  };

  const w = new Writer(s, printer);
  const firstTemp = Math.min(printer.maxTemp, s.temp + (printer.firstLayerExtraTemp ?? 0));
  w.raw(...printer.startGcode(firstTemp), `M204 S${s.acceleration}`);
  [w.x, w.y, w.z] = printer.startAt;
  w.filament = printer.priming;
  w.seconds = printer.warmUp;
  const preview = [];
  let printed = 0;
  // Everything a new layer needs before its first line, for raft and part alike.
  const startLayer = (z, first) => {
    w.raw(';LAYER_CHANGE', `;Z:${num(z, 3)}`, `;LAYER:${printed}`);
    w.retract();
    w.zeroE();
    // Cross the bed a little high, then come down, as the maker's files do.
    if (printed === 0 && printer.approachZ) { w.moveZ(printer.approachZ); w.travel(first[0], first[1]); }
    w.moveZ(z);
    if (printed === 1) {
      if (s.fan > 0) w.raw(`M106 S${Math.round((s.fan * 255) / 100)}`);
      if (firstTemp !== s.temp) w.raw(`M104 S${s.temp}`);
    }
    printed++;
  };
  if (s.raft) printRaft(footprint, box, height, s, w, startLayer, preview);
  let emptyLayers = 0, weak = 0;

  for (let i = 0; i < count; i++) {
    for (let k = i; k <= i + Math.max(s.topLayers, root); k++) plan(k);
    if (i % 5 === 0) onProgress(props ? 0.3 + (i / count) * 0.7 : i / count);
    const p = plans[i];
    plans[i] = null;
    if (!p) emptyLayers++;
    const prop = props?.layer(i), part = p && p.walls[0].length > 0;
    if (!part && !prop) continue;
    const l = i === 0 ? firstLine : midLine;
    const sparse = sparseMap(solid, i, count, s, skin);
    if (part) rootNecks(sparse, necks, i, root, skin);
    weak = Math.max(weak, standing(necks, solid, i, h, count, skin));
    if (i - root - 1 >= 0) necks[i - root - 1] = null;
    const old = i - Math.max(s.bottomLayers, Math.round(NECK.step / h)) - 1;
    if (old >= 0) solid[old] = null;
    

    const jobs = prop ? propJobs(prop, i, s) : [];
    if (part) { const last = jobs.length ? jobs[jobs.length - 1].pts.at(-1) : [w.x, w.y]; jobs.push(...layerJobs(p, l, i, s, skin, sparse, last)); }
    if (!jobs.length) continue;
    const v = coolSpeed(jobs, i, s);
    startLayer(top(i) + lift, jobs[0].pts[0]);
    const shown = [];
    let lastKind = -1;
    for (const job of jobs) {
      if (job.kind !== lastKind) { w.raw(`;TYPE:${['Outer wall', 'Inner wall', 'Sparse infill', 'Solid infill', '', 'Support material'][job.kind]}`); lastKind = job.kind; }
      w.travel(job.pts[0][0], job.pts[0][1]);
      for (let k = 1; k < job.pts.length; k++) {
        const a = job.pts[k - 1], c = job.pts[k];
        w.extrude(c[0], c[1], job.slot ? (l.perMm * (a[2] + c[2])) / 2 / l.step : l.perMm, v);
        shown.push(a[0], a[1], c[0], c[1], job.kind);
      }
    }
    preview.push({ z: top(i) + lift, moves: new Float32Array(shown) });
  }
  if (!preview.length) throw new SliceError('Nothing came out. The walls of this model may be thinner than 0.4 mm. Try making it bigger.');
  w.raw(...printer.endGcode());

  const grams = (w.filament * filamentArea * printer.filamentDensity) / 1000;
  const head = [
    ...(printer.header?.({ seconds: w.seconds, filament: w.filament, temp: s.temp, infill: s.infill, layerHeight: h, min: [b.min[0], b.min[1], 0], max: [b.max[0], b.max[1], height + lift] }) ?? []),
    '; made by PrintForge Web',
    `; printer: ${printer.name}`,
    `; model: ${name.replace(/[^\x20-\x7e]/g, '')}`,
    `; ${h} mm layers, ${s.walls} walls, ${s.infill}% infill, ${s.temp} C, flow ${s.flow}, ${s.speed} mm/s${s.raft ? ', raft' : ''}${s.supports ? ', supports' : ''}${s.thicken ? `, thin parts at least ${s.thicken} mm` : ''}${s.fit ? `, fit ${s.fit > 0 ? '+' : ''}${s.fit} mm` : ''}`,
    `; filament: ${(w.filament / 1000).toFixed(2)} m, ${grams.toFixed(2)} g`,
    `; estimated time: ${formatTime(w.seconds)}`,
  ];
  const gcode = head.concat(w.out).join('\n') + '\n';
  const check = audit(gcode, printer);
  if (check.problems.length) throw new Error(`Safety check stopped this file: ${check.problems.join('; ')}.`);
  onProgress(1);
  return { gcode, preview, seconds: w.seconds, grams, metres: w.filament / 1000, layers: count, emptyLayers, weak, settings: s, box: check.box };
}

/**
 * Prints the throwaway base: an edge line, then lines across it, for each raft layer.
 * Tall parts can be knocked over, so they keep the full 5 mm around them. Low ones need much less.
 */
function printRaft(footprint, box, height, s, w, startLayer, preview) {
  const pad = RAFT_REACH + 0.5;
  const around = new Region({ minX: box.minX - pad, maxX: box.maxX + pad, minY: box.minY - pad, maxY: box.maxY + pad }, pad);
  if (!around.load(footprint)) throw new SliceError('Nothing flat touches the bed, so it has nothing to stand on. Turn the model.');
  const trim = 2.6 * Math.min(1, Math.max(0, (60 - height) / 40));
  for (const layer of RAFT) {
    const r = { ...layer, out: layer.out - trim };
    const v = Math.min(r.speed, s.speed), perMm = r.perMm * s.flow;
    const jobs = around.loopsAt(-r.out).map((loop) => [...loop, loop[0]]);
    const pool = scanlines(around.loopsAt(-(r.out - r.w * 0.6)), r.step, r.angle).map(([, x0, y0, x1, y1]) => [[x0, y0], [x1, y1]]);
    let at = jobs[jobs.length - 1][0];
    while (pool.length) {
      let bi = 0, bd = Infinity, flip = false;
      pool.forEach(([p, q], n) => {
        const d0 = (p[0] - at[0]) ** 2 + (p[1] - at[1]) ** 2, d1 = (q[0] - at[0]) ** 2 + (q[1] - at[1]) ** 2;
        if (d0 < bd) { bd = d0; bi = n; flip = false; }
        if (d1 < bd) { bd = d1; bi = n; flip = true; }
      });
      const job = pool.splice(bi, 1)[0];
      if (flip) job.reverse();
      jobs.push(job);
      at = job[1];
    }
    startLayer(r.z, jobs[0][0]);
    w.raw(';TYPE:Support material');
    const shown = [];
    for (const pts of jobs) {
      w.travel(pts[0][0], pts[0][1]);
      for (let k = 1; k < pts.length; k++) {
        w.extrude(pts[k][0], pts[k][1], perMm, v);
        shown.push(pts[k - 1][0], pts[k - 1][1], pts[k][0], pts[k][1], KIND.RAFT);
      }
    }
    preview.push({ z: r.z, moves: new Float32Array(shown) });
  }
}

/** Props: a single edge line, loose lines inside, and closer lines just under the part. */
function propJobs(prop, i, s) {
  const jobs = prop.edge.map((loop) => ({ kind: KIND.SUPPORT, pts: [...loop, loop[0]] }));
  const inside = scanlines(prop.edge, i === 0 && !s.raft ? 1.2 : SUPPORT.spacing, 90).concat(scanlines(prop.roof, SUPPORT.roof, 0));
  let at = jobs[jobs.length - 1].pts.at(-1);
  while (inside.length) {
    let bi = 0, bd = Infinity, flip = false;
    inside.forEach(([, x0, y0, x1, y1], n) => {
      const d0 = (x0 - at[0]) ** 2 + (y0 - at[1]) ** 2, d1 = (x1 - at[0]) ** 2 + (y1 - at[1]) ** 2;
      if (d0 < bd) { bd = d0; bi = n; flip = false; }
      if (d1 < bd) { bd = d1; bi = n; flip = true; }
    });
    const [, x0, y0, x1, y1] = inside.splice(bi, 1)[0], pts = flip ? [[x1, y1], [x0, y0]] : [[x0, y0], [x1, y1]];
    jobs.push({ kind: KIND.SUPPORT, pts });
    at = pts[1];
  }
  return jobs;
}

/** Marks where the fill may be sparse: solid here and in every skin layer above and below. */
function sparseMap(solid, i, count, s, skin) {
  const out = new Uint8Array(skin.cols * skin.rows);
  if (s.infill >= 100 || i < s.bottomLayers || i + s.topLayers >= count) return out;
  out.set(solid[i]);
  for (let k = i - s.bottomLayers; k <= i + s.topLayers; k++) {
    const m = solid[k];
    for (let c = 0; c < out.length; c++) out[c] &= m[c];
  }
  return out;
}

/** Turns the fill solid in and around every neck near this layer. */
function rootNecks(sparse, necks, i, root, skin) {
  let marks = null;
  for (let k = Math.max(0, i - root); k <= i + root && k < necks.length; k++) {
    if (!necks[k]) continue;
    marks ??= new Uint8Array(sparse.length);
    const m = necks[k].mask;
    for (let c = 0; c < m.length; c++) marks[c] |= m[c];
  }
  if (!marks) return;
  const near = distanceTo(marks, skin.cols, skin.rows);
  for (let c = 0; c < sparse.length; c++) if (near[c] * skin.cell <= NECK.around) sparse[c] = 0;
}

/** The width of a thin post standing on something wider that goes up at least 3 mm more. 0 if none starts here. */
function standing(necks, solid, i, h, count, skin) {
  const up = Math.round(3 / h), here = necks[i], below = solid[i - Math.round(NECK.step / h)];
  if (!here || !below || i + up >= count || !necks[i + up]) return 0;
  let widest = 0;
  for (const p of here.list) {
    const c = skin.at(p.x, p.y);
    if (p.wide >= NECK.weak || p.wide < 2 || c < 0 || !necks[i + up].mask[c]) continue;
    // A shoulder: just outside the post there's nothing here, but there was a moment ago.
    let ledge = 0;
    for (let k = 0; k < 8; k++) {
      const r = p.wide / 2 + 1, q = skin.at(p.x + r * Math.cos((k * Math.PI) / 4), p.y + r * Math.sin((k * Math.PI) / 4));
      if (q >= 0 && below[q] && !solid[i][q]) ledge++;
    }
    if (ledge >= 6) widest = Math.max(widest, p.wide);
  }
  return widest;
}

/** Everything one layer prints, in order: each island's inner walls, outer wall, then fill. */
function layerJobs(p, l, i, s, skin, sparse, start) {
  const islands = new Map();
  const of = (id) => { if (!islands.has(id)) islands.set(id, { walls: [], slots: [], fill: [] }); return islands.get(id); };
  p.walls.forEach((loops, k) => loops.forEach((loop) => of(loop.island).walls.push({ k, loop })));
  p.slots.forEach((path) => of(path.island).slots.push(path));
  p.fill.forEach((loop) => of(loop.island).fill.push(loop));

  const jobs = [];
  let at = start;
  const left = [...islands.values()].filter((g) => g.walls.length);
  while (left.length) {
    let bi = 0, bd = Infinity;
    left.forEach((g, n) => { const q = g.walls[0].loop[0], d = (q[0] - at[0]) ** 2 + (q[1] - at[1]) ** 2; if (d < bd) { bd = d; bi = n; } });
    const g = left.splice(bi, 1)[0];
    const deep = Math.max(...g.walls.map((x) => x.k));
    for (let k = deep; k >= 0; k--) {
      const loops = g.walls.filter((x) => x.k === k).map((x) => x.loop);
      while (loops.length) {
        let li = 0, ld = Infinity;
        loops.forEach((lp, n) => { const q = lp[0], d = (q[0] - at[0]) ** 2 + (q[1] - at[1]) ** 2; if (d < ld) { ld = d; li = n; } });
        const lp = loops.splice(li, 1)[0];
        const from = seam(lp);
        const pts = [...lp.slice(from), ...lp.slice(0, from), lp[from]];
        jobs.push({ kind: k === 0 ? KIND.OUTER : KIND.INNER, pts });
        at = pts[pts.length - 1];
      }
    }
    while (g.slots.length) {
      let bi = 0, bd = Infinity;
      g.slots.forEach((q, n) => { const d = (q[0][0] - at[0]) ** 2 + (q[0][1] - at[1]) ** 2; if (d < bd) { bd = d; bi = n; } });
      const pts = g.slots.splice(bi, 1)[0];
      jobs.push({ kind: KIND.SOLID, slot: true, pts });
      at = pts[pts.length - 1];
    }
    if (g.fill.length) at = fillJobs(jobs, g.fill, l, i, s, skin, sparse, at);
  }
  return jobs;
}

/** Start each loop at its back corner, so the little start marks line up in one place. */
function seam(loop) {
  let best = 0, score = -Infinity;
  loop.forEach(([x, y], n) => { const v = y + x * 0.05; if (v > score) { score = v; best = n; } });
  return best;
}

function fillJobs(jobs, loops, l, i, s, skin, sparse, at) {
  const every = s.infill <= 0 ? Infinity : Math.max(1, Math.round(100 / s.infill));
  const pieces = [];
  for (const [k, x0, y0, x1, y1] of scanlines(loops, l.step, i % 2 ? -45 : 45)) {
    const len = Math.hypot(x1 - x0, y1 - y0), n = Math.max(1, Math.ceil(len / 0.3));
    const onGrid = every !== Infinity && ((k % every) + every) % every === 0;
    const isSparse = (q) => { const c = skin.at(x0 + ((x1 - x0) * (q + 0.5)) / n, y0 + ((y1 - y0) * (q + 0.5)) / n); return c >= 0 && sparse[c] === 1; };
    let run = 0, cur = isSparse(0);
    for (let q = 1; q <= n; q++) {
      const v = q < n ? isSparse(q) : !cur;
      if (v === cur) continue;
      if (!cur || onGrid) {
        const a = run / n, z = q / n;
        if (((z - a) * len) >= 0.35) pieces.push({ kind: cur ? KIND.SPARSE : KIND.SOLID, pts: [[x0 + (x1 - x0) * a, y0 + (y1 - y0) * a], [x0 + (x1 - x0) * z, y0 + (y1 - y0) * z]] });
      }
      run = q; cur = v;
    }
  }
  // Solid lines first, then sparse, always taking the nearest end next.
  for (const kind of [KIND.SOLID, KIND.SPARSE]) {
    const pool = pieces.filter((x) => x.kind === kind);
    while (pool.length) {
      let bi = 0, bd = Infinity, flip = false;
      for (let n = 0; n < pool.length; n++) {
        const [p, q] = pool[n].pts;
        const d0 = (p[0] - at[0]) ** 2 + (p[1] - at[1]) ** 2, d1 = (q[0] - at[0]) ** 2 + (q[1] - at[1]) ** 2;
        if (d0 < bd) { bd = d0; bi = n; flip = false; }
        if (d1 < bd) { bd = d1; bi = n; flip = true; }
      }
      const job = pool[bi];
      pool[bi] = pool[pool.length - 1]; pool.pop();
      if (flip) job.pts.reverse();
      jobs.push(job);
      at = job.pts[1];
    }
  }
  return at;
}

/** Tiny layers print slower so each one can set before the next lands on it. */
function coolSpeed(jobs, i, s) {
  if (i === 0) return s.raft ? Math.min(s.speed, 20) : s.speed;
  let len = 0;
  for (const j of jobs) for (let k = 1; k < j.pts.length; k++) len += Math.hypot(j.pts[k][0] - j.pts[k - 1][0], j.pts[k][1] - j.pts[k - 1][1]);
  const want = len / s.minLayerSeconds;
  return Math.min(s.speed, Math.max(Math.min(s.minSpeed, s.speed), want));
}

/** What to tell the person. A printer known to run late gets a range instead of one hopeful number. */
export function timeRange(sec, printer) {
  return printer.slowest ? `${formatTime(sec)} to ${formatTime(sec * printer.slowest)}` : formatTime(sec);
}

export function formatTime(sec) {
  const m = Math.max(1, Math.round(sec / 60));
  return m < 60 ? `${m} min` : `${Math.floor(m / 60)} h ${m % 60} min`;
}
