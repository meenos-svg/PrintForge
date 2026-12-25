import test from 'node:test';
import assert from 'node:assert/strict';
import { parseStl, place, rotate90, boundsOf, StlError } from '../slicer/stl.js';
import { slice, checkFit, advise, SliceError, KIND } from '../slicer/slicer.js';
import { audit } from '../slicer/gcode.js';
import { K10, cleanSettings } from '../slicer/printers.js';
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
  near(plastic(run(hollow, { infill: 100 })), 8000 - 2744, 6, 'hollow box mm3');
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
