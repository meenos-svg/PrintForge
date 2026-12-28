import test from 'node:test';
import assert from 'node:assert/strict';
import { parseStl, place, rotate90, boundsOf, StlError } from '../slicer/stl.js';
import { Region, cutMesh } from '../slicer/region.js';
import { Supports, SUPPORT, distanceTo } from '../slicer/support.js';
import { cleanAddress } from '../send.js';
import { slice, timeRange, checkFit, advise, SliceError, KIND } from '../slicer/slicer.js';
import { audit } from '../slicer/gcode.js';
import { K10, TINA2C, RAFT, cleanSettings } from '../slicer/printers.js';
import { box, dumbbell, sphere, torus, join, flip, toStl, toTextStl } from './shapes.mjs';

const FIL = Math.PI * 0.875 ** 2;
const run = (m, s = {}, cx = 50, cy = 50) => slice(place(m, 1, cx, cy), s);
const plastic = (r) => (r.metres * 1000 - 18) * FIL; // less the two starting lines
const near = (got, want, pct, what) => assert.ok(Math.abs(got - want) / want < pct / 100, `${what}: got ${got.toFixed(0)}, want ${want.toFixed(0)} within ${pct}%`);
const moves = (r) => r.preview.flatMap((l) => { const o = []; for (let i = 0; i < l.moves.length; i += 5) o.push([...l.moves.slice(i, i + 5), l.z]); return o; });

test('start and end are the ones that already printed on a K10', () => {
  const g = run(box(10, 10, 10)).gcode.split('\n').filter((l) => !l.startsWith(';'));
  assert.deepEqual(g.slice(0, 12), ['G90', 'M82', 'M104 S215', 'G28', 'M109 S215', 'G92 E0', 'G1 X10 Y2 Z0.3 F1200', 'G1 X90 Y2 E9 F600', 'G1 X90 Y3.5 F1200', 'G1 X10 Y3.5 E18 F600', 'G92 E0', 'G1 Z1.0 F600']);
  assert.deepEqual(g.slice(-9), ['G91', 'G1 E-1 F300', 'G1 Z5 F600', 'G90', 'M104 S0', 'M107', 'G1 X0 Y95 F2000', 'M84', '']);
});

test('never asks for bed heat, stays on the bed, never tops 40 mm/s', () => {
  const r = run(box(96, 90, 6), { speed: 999, temp: 999 }, 50, 51);
  assert.doesNotMatch(r.gcode, /M140|M190|M141|M191/);
  assert.match(r.gcode, /M109 S230/);
  const a = audit(r.gcode, K10);
  assert.deepEqual(a.problems, []);
  assert.ok(a.topSpeed <= 40);
});

test('the check catches a bad file', () => {
  const ok = run(box(10, 10, 2)).gcode;
  const spoil = (from, to) => audit(ok.replace(from, to), K10).problems.length;
  assert.equal(spoil('zzz', ''), 0);
  assert.ok(spoil('G28', 'G28\nM190 S60'));
  assert.ok(spoil('M109 S215', 'M109 S260'));
  assert.ok(spoil(';LAYER:1\n', ';LAYER:1\nG1 X140 Y20\n'));
  assert.ok(spoil(';LAYER:1\n', ';LAYER:1\nG1 X20 Y20 F9000\n'));
  assert.ok(spoil('M104 S0', ''));
});

test('a cube comes out the right size and weight', () => {
  const r = run(box(20, 20, 20), { infill: 100 });
  near(plastic(r), 8000, 4, 'solid cube mm3');
  const outer = moves(r).filter((m) => m[4] === KIND.OUTER && m[5] > 1);
  for (const [i, want] of [[0, 40.2], [1, 40.2]]) assert.ok(Math.abs(Math.min(...outer.map((m) => m[i])) - want) < 0.02);
  for (const i of [0, 1]) assert.ok(Math.abs(Math.max(...outer.map((m) => m[i])) - 59.8) < 0.02);
  assert.equal(r.layers, 99); // 19.9 mm, rounded the same way OrcaSlicer does
});

test('solid skins, sparse middle', () => {
  const r = run(box(30, 30, 10));
  const kinds = (i) => new Set(Array.from({ length: r.preview[i].moves.length / 5 }, (_, k) => r.preview[i].moves[k * 5 + 4]));
  for (const i of [0, 1, 2, r.layers - 1, r.layers - 4]) { assert.ok(kinds(i).has(KIND.SOLID)); assert.ok(!kinds(i).has(KIND.SPARSE), `layer ${i}`); }
  const mid = kinds(r.layers >> 1);
  assert.ok(mid.has(KIND.SPARSE) && !mid.has(KIND.SOLID));
});

test('fill lines tuck into the wall by about a quarter line, no more', () => {
  const r = run(box(20, 20, 6), { infill: 100 });
  const step = 0.4 - 0.2 * (1 - Math.PI / 4);
  const wallEdge = 40 + 0.4 + 2 * step; // inner edge of the third wall
  const left = Math.min(...moves(r).filter((m) => m[4] === KIND.SOLID && m[5] > 1).flatMap((m) => [m[0], m[2]]));
  const overlap = wallEdge - (left - 0.2);
  assert.ok(overlap > 0.06 && overlap < 0.14, `overlap ${overlap.toFixed(3)} mm`);
});

test('a thin neck keeps its walls and the ends keep their fill', () => {
  const area = 20 * 20 * 2 + 15 * 1.2;
  const r = run(dumbbell(1.2, 4), { infill: 100 });
  near(plastic(r), area * 4, 6, 'dumbbell mm3');
  const inNeck = moves(r).filter((m) => m[4] === KIND.OUTER && Math.min(m[0], m[2]) < 48 && Math.max(m[0], m[2]) > 52);
  assert.ok(inNeck.length >= r.layers * 2, 'both sides of the neck are walled on every layer');
});

test('holes stay open', () => {
  const r = run(torus(15, 5), { infill: 100 });
  near(plastic(r), 2 * Math.PI ** 2 * 15 * 25, 6, 'ring mm3');
  assert.ok(moves(r).every((m) => Math.hypot((m[0] + m[2]) / 2 - 50, (m[1] + m[3]) / 2 - 50) > 9.9));
});

test('a ball, an inside-out ball and a hollow box', () => {
  const want = (4 / 3) * Math.PI * 1000;
  near(plastic(run(sphere(10), { infill: 100 })), want, 6, 'ball mm3');
  near(plastic(run(flip(sphere(10)), { infill: 100 })), want, 6, 'inside-out ball mm3');
  const hollow = join(box(20, 20, 20), flip(box(14, 14, 14, [3, 3, 3])));
  near(plastic(run(hollow, { infill: 100 })), 8000 - 2744, 7, 'hollow box mm3');
});

test('overlapping bodies print as one', () => {
  const m = join(box(20, 10, 10), box(20, 10, 10, [10, 0, 0]));
  const r = run(m, { infill: 100 });
  near(plastic(r), 3000, 5, 'joined boxes mm3');
  const seamLines = moves(r).filter((v) => v[4] === KIND.OUTER && Math.abs(v[0] - v[2]) < 0.1 && Math.abs(v[0] - 50) < 6 && Math.abs(v[1] - v[3]) > 0.5);
  assert.equal(seamLines.length, 0, 'no wall through the middle');
});

test('a mesh with a missing triangle still slices without flooding', () => {
  const m = box(20, 20, 20).slice(0, -9);
  const r = run(m, { infill: 100 });
  assert.ok(plastic(r) < 8400);
  assert.ok(moves(r).every((v) => v[0] > 39.9 && v[0] < 60.1 && v[1] > 39.9 && v[1] < 60.1));
});

test('every layer is there and only goes up', () => {
  const r = run(sphere(12));
  const zs = r.preview.map((l) => l.z);
  assert.ok(zs.every((z, i) => i === 0 || z > zs[i - 1]));
  assert.equal(r.preview.length, r.layers);
});

test('every pull-back is pushed back in full before printing again', () => {
  let e = 0, owed = 0, pulls = 0;
  for (const l of run(torus(12, 4)).gcode.split('\n')) {
    if (l === 'G91') break;
    if (l === 'G92 E0') { e = 0; continue; }
    const m = /E(-?[\d.]+)/.exec(l);
    if (!m) continue;
    const step = +m[1] - e;
    e = +m[1];
    if (/X/.test(l)) { assert.ok(step > 0 && owed < 1e-3, l); } else { owed -= step; if (step < 0) pulls++; assert.ok(owed > -1e-3 && owed < 4.501, l); }
  }
  assert.ok(pulls > 20);
});

test('says no to things that do not fit', () => {
  assert.throws(() => run(box(120, 10, 10)), /Too big/);
  assert.throws(() => run(box(10, 10, 99)), /Too tall/);
  assert.throws(() => run(box(30, 30, 5), {}, 90, 50), /hangs off/);
  assert.throws(() => run(box(30, 30, 5), {}, 50, 16), /front/);
  assert.equal(checkFit(boundsOf(place(box(80, 25, 4), 1, 50, 75))), null);
  assert.ok(new SliceError('x') instanceof Error);
});

test('warns about parts in the air and tiny feet', () => {
  assert.deepEqual(advise(box(20, 20, 20)), []);
  assert.equal(advise(sphere(10)).length, 2);
});

test('settings are kept in range', () => {
  const s = cleanSettings({ temp: 500, speed: 0, walls: 2.6, infill: -5, layerHeight: 'abc', flow: '' });
  assert.deepEqual([s.temp, s.speed, s.walls, s.infill, s.layerHeight, s.flow], [230, 5, 3, 0, 0.2, 1]);
});

test('reads both kinds of STL and refuses other files', () => {
  const m = box(3, 4, 5);
  assert.deepEqual([...parseStl(toStl(m))], [...m]);
  assert.deepEqual([...parseStl(toTextStl(m))], [...m]);
  assert.throws(() => parseStl(new TextEncoder().encode('hello there, this is not a model at all').buffer), StlError);
  assert.throws(() => parseStl(new ArrayBuffer(4)), StlError);
  assert.deepEqual(boundsOf(rotate90(m, 'x')).size.map(Math.round), [3, 5, 4]);
});

const tina = (m, s = {}, cx = 50, cy = 50) => slice(place(m, 1, cx, cy), s, { printer: TINA2C });
const code = (r) => r.gcode.split('\n').map((l) => l.split(';')[0].trim()).filter(Boolean);

test('Tina2C files name the printer first and start and end like the ones it already printed', () => {
  const r = tina(box(20, 20, 10));
  assert.equal(r.gcode.split('\n')[0], ';MachineType:TINA2C');
  const g = code(r);
  assert.deepEqual(g.slice(0, 25), ['M203 Z15', 'M104 S150', 'G28 Z', 'G28 X Y', 'G1 X55 Y55 F1000', 'G29', 'M107', 'G90', 'M82', 'G1 X-6 Y0 F6000', 'G1 Z0 F2000', 'M109 S215', 'G92 E0', 'G1 E20 F200', 'M400', 'G92 E0', 'G1 E-3 F1800', 'G12', 'G1 Z3', 'M203 Z5', 'G21', 'G90', 'M82', 'G92 E0', 'M204 S500']);
  assert.deepEqual(g.slice(-9), ['M104 S0', 'M140 S0', 'M107', 'G92 E0', 'G0 E-1 F300', 'G28 X', 'G28 Z F300', 'G1 Y60 F1000', 'M84']);
  assert.ok(g.includes('M104 S200'));
  assert.deepEqual(audit(r.gcode, TINA2C).problems, []);
  assert.ok(audit(r.gcode.replace('G29', 'G29\nM190 S50'), TINA2C).problems.length);
  assert.ok(audit(r.gcode.replace(';LAYER:3\n', ';LAYER:3\nG1 X-6 Y20\n'), TINA2C).problems.length);
});

test('the two printers never get each other\'s files', () => {
  assert.doesNotMatch(run(box(10, 10, 5)).gcode, /MachineType|G29|G12|M140/);
  assert.ok(audit(tina(box(10, 10, 5)).gcode, K10).problems.length);
});

for (const [who, printer, go] of [['Tina2C', TINA2C, tina], ['K10', K10, (m, s, x, y) => run(m, { ...s, raft: 1 }, x, y)]]) test(`${who}: the part sits just above its raft and the raft reaches all round`, () => {
  const r = go(box(20, 20, 10));
  assert.deepEqual(r.preview.slice(0, 4).map((l) => l.z), RAFT.map((l) => l.z));
  assert.ok(Math.abs(r.preview[4].z - (1.1 + printer.raftGap + 0.2)) < 1e-6);
  assert.ok(Math.abs(r.preview.at(-1).z - (1.1 + printer.raftGap + 10)) < 0.11);
  const raft = moves(r).filter((m) => m[4] === KIND.RAFT);
  for (const i of [0, 1]) { assert.ok(Math.abs(Math.min(...raft.map((m) => m[i])) - 37.6) < 0.2); assert.ok(Math.abs(Math.max(...raft.map((m) => m[i])) - 62.4) < 0.2); }
  // A tall part keeps the full 5 mm, so it can't be knocked over.
  const tall = moves(go(box(20, 20, 60))).filter((m) => m[4] === KIND.RAFT);
  assert.ok(Math.abs(Math.min(...tall.map((m) => m[0])) - 35) < 0.2);
  // Under the part the top of the raft has no gaps wider than a line.
  const top = moves(r).filter((m) => m[5] === 1.1);
  const len = top.reduce((a, m) => a + Math.hypot(m[2] - m[0], m[3] - m[1]), 0);
  near(len * 0.355, 21.2 ** 2, 8, 'raft cover mm2');
});

test('a raft fits a ring, two loose feet and the biggest part, and says no past that', () => {
  assert.ok(tina(torus(15, 5)).layers > 10);
  assert.ok(tina(join(box(8, 8, 5), box(8, 8, 5, [40, 0, 0]))).layers > 10);
  assert.ok(tina(box(87, 87, 3)).layers > 5);
  assert.throws(() => tina(box(92, 20, 3)), /with its raft/);
  assert.throws(() => tina(box(20, 20, 3), {}, 14, 50), /raft/);
});

test('the K10 shows a time range that covers how long it really took', () => {
  assert.equal(timeRange(660, K10), '11 min to 20 min');
  assert.equal(timeRange(720, TINA2C), '12 min');
});

test('files only ever go to an address inside the home', () => {
  assert.equal(cleanAddress(' http://192.168.1.50/ '), '192.168.1.50');
  assert.equal(cleanAddress('10.0.0.96'), '10.0.0.96');
  for (const bad of ['8.8.8.8', 'example.com', '192.168.1', '192.168.1.500', '172.40.1.1', '192.168.1.5@evil.com', '']) assert.equal(cleanAddress(bad), null);
});

// A bear with arms straight out and thin round ears, like the first real toy that lost its ears.
const bend = (m, x, y, z, sx = 1, sy = 1, sz = 1) => m.map((v, i) => (i % 3 === 0 ? v * sx + x : i % 3 === 1 ? v * sy + y : v * sz + z));
const bear = join(box(5, 6, 8, [-6, -3, 0]), box(5, 6, 8, [1, -3, 0]), bend(sphere(7), 0, 0, 13), bend(sphere(7), 0, 0, 25),
  bend(sphere(1), -9, 0, 15, 6, 1.5, 1.5), bend(sphere(1), 9, 0, 15, 6, 1.5, 1.5), bend(sphere(3), -7, 0, 32, 1, 0.25, 1), bend(sphere(3), 7, 0, 32, 1, 0.25, 1));
const props = (r) => moves(r).filter((m) => m[4] === KIND.SUPPORT);
const wideY = (r, z, x0, x1) => { const m = moves(r).filter((q) => q[4] === KIND.OUTER && Math.abs(q[5] - z) < 0.11 && q[0] > x0 && q[0] < x1); return Math.max(...m.map((q) => q[1])) - Math.min(...m.map((q) => q[1])) + 0.42; };

test('supports reach the arms, keep clear of the part and stay on the bed', () => {
  for (const [go, printer] of [[tina, TINA2C], [run, K10]]) {
    const r = go(bear, { supports: 1 }), p = props(r);
    assert.ok(p.length > 200);
    assert.deepEqual(audit(r.gcode, printer).problems, []);
    // Under both arms, from the bottom layer up.
    const low = Math.min(...p.map((m) => m[5]));
    assert.ok(low < 1.7);
    assert.ok(p.some((m) => m[0] < 38 && m[5] === low) && p.some((m) => m[0] > 62 && m[5] === low));
    // Props never run through the walls of the same layer.
    for (const l of r.preview) {
      const all = []; for (let k = 0; k < l.moves.length; k += 5) all.push(l.moves.slice(k, k + 5));
      const walls = all.filter((m) => m[4] === KIND.OUTER);
      for (const m of all) if (m[4] === KIND.SUPPORT) for (const o of walls) assert.ok(Math.hypot(m[0] - o[0], m[1] - o[1]) > 0.3, `prop touches the wall at ${l.z}`);
    }
  }
});

test('a prop stops 0.4 mm short of what it holds, since 0.2 fused on a real print', () => {
  const r = tina(join(box(6, 6, 20), box(20, 6, 3, [6, 0, 15])), { supports: 1 });
  const roof = Math.max(...props(r).map((m) => m[5]));
  assert.ok(Math.abs(roof - (1.36 + 15 - 0.4)) < 0.02, `top prop at ${roof}`);
});

test('nothing in mid-air means no props at all', () => {
  assert.equal(run(box(20, 20, 10), { supports: 1 }).gcode.replace(', supports', ''), run(box(20, 20, 10)).gcode);
});

test('thickening fattens thin ears and leaves the rest alone', () => {
  const plain = tina(bear), thick = tina(bear, { thicken: 3 });
  assert.ok(wideY(plain, 33.4, 52, 63) < 1.7);
  near(wideY(thick, 33.4, 52, 63), 3, 8, 'ear thickness');
  near(wideY(thick, 26.4, 43, 57), wideY(plain, 26.4, 43, 57), 2, 'head');
  near(run(box(20, 20, 10), { thicken: 3 }).grams, run(box(20, 20, 10)).grams, 2, 'plain box');
});

test('small ledges get no props, and no prop is a thin post', () => {
  // A post with a 1.2 mm ledge high up, like the wings on a chess piece.
  const ledge = tina(join(box(12, 12, 40), box(3, 3, 6, [12, 4, 40]).map((v, i) => (i % 3 === 0 ? v - 1.8 : v)), box(12, 12, 6, [0, 0, 40])), { supports: 1 });
  assert.equal(props(ledge).length, 0);
  // Two arms do get them, each wide enough to stand.
  const arms = join(box(12, 10, 3, [9, -2, 0]), box(6, 6, 11, [12, 0, 3]), box(30, 6, 4, [0, 0, 14]));
  const r = tina(arms, { supports: 1 });
  for (const side of [(x) => x < 50, (x) => x > 50]) {
    const p = props(r).filter((m) => side(m[0]) && Math.abs(m[5] - 8.36) < 0.05);
    assert.ok(p.length > 3);
    for (const i of [0, 1]) assert.ok(Math.max(...p.map((m) => m[i])) - Math.min(...p.map((m) => m[i])) > 1.2);
  }
});

test('props narrow to slim legs, stay held up, and keep clear of the part', () => {
  const h = 0.2, cell = SUPPORT.cell, table = join(box(6, 30, 24, [-3, -15, 0]), box(40, 30, 4, [-20, -15, 24])); // a wide flat underside
  const b = boundsOf(table), size = { minX: b.min[0] - 2, maxX: b.max[0] + 2, minY: b.min[1] - 2, maxY: b.max[1] + 2 }, zs = [];
  for (let z = h / 2; z < b.max[2]; z += h) zs.push(z);
  const s = new Supports(size, h), parts = [];
  for (const cut of cutMesh(table, zs)) { const r = new Region(size, 1); s.add(r.load(cut) ? r : null); }
  parts.push(...s.masks);
  assert.ok(s.plan());
  const { cols, rows } = s.grid, count = (m) => (m ? m.reduce((a, v) => a + v, 0) : 0), top = s.props.findLastIndex(Boolean);
  assert.ok(count(s.props[60]) < count(s.props[top]) * 0.5, `legs are much slimmer than the top: ${count(s.props[60])} of ${count(s.props[top])}`);
  const under = parts.findIndex((m, j) => j > 60 && count(m) > count(parts[60]) * 2);
  assert.ok((under - top - 1) * h >= 0.29, 'a gap above that lets it snap off');
  for (let j = 1; j <= top; j++) {
    const p = s.props[j];
    if (!p) continue;
    const held = distanceTo(p.map((_, q) => s.props[j - 1]?.[q] || parts[j - 1][q] ? 1 : 0), cols, rows), part = distanceTo(parts[j], cols, rows);
    for (let q = 0; q < p.length; q++) if (p[q]) {
      assert.ok(held[q] * cell <= 0.7, `layer ${j} is held up`);
      assert.ok(part[q] * cell > 0.9, `layer ${j} keeps clear of the part`);
    }
  }
});

const ring = (R, r, h, n = 180) => {
  const o = [], p = (d, i, z) => [d * Math.cos((2 * Math.PI * (i % n)) / n), d * Math.sin((2 * Math.PI * (i % n)) / n), z];
  const quad = (a, b, c, d) => o.push(...a, ...b, ...c, ...a, ...c, ...d);
  for (let i = 0; i < n; i++) { const j = i + 1; quad(p(R, i, 0), p(R, j, 0), p(R, j, h), p(R, i, h)); quad(p(r, j, 0), p(r, i, 0), p(r, i, h), p(r, j, h)); quad(p(R, i, h), p(R, j, h), p(r, j, h), p(r, i, h)); quad(p(R, j, 0), p(R, i, 0), p(r, i, 0), p(r, j, 0)); }
  return new Float32Array(o);
};

test('a ring has no bar across it, as one real print did', () => {
  for (const [R, r] of [[34.4, 33.2], [20, 18], [30, 25]]) for (const at of [50, 50.013, 49.97]) {
    for (const m of moves(tina(ring(R, r, 3), {}, at, at))) if (m[4] !== KIND.RAFT) assert.ok(Math.hypot((m[0] + m[2]) / 2 - at, (m[1] + m[3]) / 2 - at) > r - 0.2, `a line crosses the ring at ${m[5]}`);
  }
});

test('thin walls come out solid, not as two loose skins', () => {
  for (const t of [1, 1.1, 1.2, 1.3, 1.4, 1.6, 1.8, 2, 2.2, 2.4]) near(plastic(run(ring(20, 20 - t, 4), { infill: 100 })), Math.PI * (400 - (20 - t) ** 2) * 4, 13, `${t} mm wall`);
});

test('holes in a downloaded model never fill across to the next piece', () => {
  // Two tubes side by side, one missing a patch on its left and the other on its right.
  const tube = (cx, drop) => { const t = ring(10, 6, 12, 60); const o = []; for (let i = 0; i < t.length; i += 9) { const k = Math.floor(i / 9 / 8); if (i / 9 % 8 < 2 && drop.includes(k)) continue; for (let j = 0; j < 9; j += 3) o.push(t[i + j] + cx, t[i + j + 1], t[i + j + 2]); } return new Float32Array(o); };
  const pair = join(tube(0, [28, 29, 30, 31]), tube(30, [58, 59, 0, 1]));
  let checked = 0;
  for (const m of moves(run(pair, {}))) if (m[5] > 1 && m[5] < 11) {
    checked++;
    assert.ok((m[0] - 50) * (m[2] - 50) > 0, `a line runs between the pieces at ${m[5]}`);
  }
  assert.ok(checked > 100);
});

// A block with a peg on top, like the neck of a ball joint.
const post = join(box(20, 20, 14), box(5, 5, 8, [7.5, 7.5, 14]));

test('a thin neck prints solid and is rooted in what it stands on', () => {
  const r = run(post, { infill: 15 }), kinds = (z) => { const o = {}; for (const m of moves(r)) if (Math.abs(m[5] - z) < 0.11 && Math.abs((m[0] + m[2]) / 2 - 50) < 2.4 && Math.abs((m[1] + m[3]) / 2 - 50) < 2.4) o[m[4]] = (o[m[4]] ?? 0) + Math.hypot(m[2] - m[0], m[3] - m[1]); return o; };
  assert.ok(!kinds(18)[KIND.SPARSE] && kinds(18)[KIND.SOLID] > 10, 'the neck is solid');
  assert.ok((kinds(10.6)[KIND.SOLID] ?? 0) > 20 && !kinds(10.6)[KIND.SPARSE], 'and so is the block just under it');
  assert.ok(kinds(5)[KIND.SPARSE] > 0, 'but not all the way down');
  assert.ok(Math.abs(r.weak - 5) < 0.6, `it is pointed out, ${r.weak}`);
  assert.equal(run(box(20, 20, 20)).weak, 0);
});

test('joint fit makes pegs fatter and holes smaller', () => {
  const wide = (fit, R, r, inner) => { const d = moves(run(ring(R, r, 3), { fit })).filter((m) => m[4] === KIND.OUTER && m[5] > 1).map((m) => Math.hypot(m[0] - 50, m[1] - 50)); return 2 * (inner ? Math.min(...d) - 0.21 : Math.max(...d) + 0.21); };
  for (const [fit, by] of [[0.2, 0.2], [-0.2, -0.2]]) {
    assert.ok(Math.abs(wide(fit, 10, 6, false) - wide(0, 10, 6, false) - by) < 0.05, 'outside');
    assert.ok(Math.abs(wide(fit, 10, 6, true) - wide(0, 10, 6, true) + by) < 0.05, 'hole');
  }
  assert.equal(run(box(10, 10, 10), { fit: 0 }).gcode, run(box(10, 10, 10)).gcode);
});
