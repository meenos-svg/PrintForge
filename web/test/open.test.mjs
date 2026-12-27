import test from 'node:test';
import assert from 'node:assert/strict';
import { openModel, joinAll } from '../slicer/open.js';
import { boundsOf, place } from '../slicer/stl.js';
import { slice } from '../slicer/slicer.js';
import { box, toStl } from './shapes.mjs';
import { zip, meshXml } from './zip.mjs';

const NS = 'xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02" xmlns:p="http://schemas.microsoft.com/3dmanufacturing/production/2015/06"';
const doc = (objects, items, unit = 'millimeter') => `<?xml version="1.0"?><!-- a <vertex/> in a comment --><model unit="${unit}" ${NS}><resources>${objects}</resources><build>${items}</build></model>`;
const obj = (id, inner, more = '') => `<object id="${id}" type="model" ${more}>${inner}</object>`;
const size = (t) => boundsOf(t).size.map((v) => +v.toFixed(2));
const volume = (t) => { let s = 0; for (let i = 0; i < t.length; i += 9) s += (t[i] * (t[i + 4] * t[i + 8] - t[i + 5] * t[i + 7]) - t[i + 1] * (t[i + 3] * t[i + 8] - t[i + 5] * t[i + 6]) + t[i + 2] * (t[i + 3] * t[i + 7] - t[i + 4] * t[i + 6])) / 6; return s; };

test('a 3MF gives the same print as the STL of the same shape', async () => {
  for (const pack of [true, false]) {
    const m = await openModel(await zip({ '3D/3dmodel.model': doc(obj(1, meshXml(box(20, 15, 10))), '<item objectid="1"/>') }, { pack }), 'part.3mf');
    const s = await openModel(toStl(box(20, 15, 10)), 'part.stl');
    assert.equal(m.pieces.length, 1);
    assert.equal(slice(place(m.pieces[0].tris, 1, 50, 50)).gcode, slice(place(s.pieces[0].tris, 1, 50, 50)).gcode);
  }
});

test('3MF units, turns, mirrors and parts kept in other files all land right', async () => {
  const inch = await openModel(await zip({ '3D/3dmodel.model': doc(obj(1, meshXml(box(1, 2, 1))), '<item objectid="1"/>', 'inch') }), 'a.3mf');
  assert.deepEqual(size(inch.pieces[0].tris), [25.4, 50.8, 25.4]);
  const turned = await openModel(await zip({
    '_rels/.rels': '<Relationships><Relationship Target="/3D/main.model" Id="r" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>',
    '3D/main.model': doc(obj(5, '<components><component p:path="/3D/Objects/a.model" objectid="1" transform="0 1 0 -1 0 0 0 0 1 0 0 0"/><component p:path="/3D/Objects/a.model" objectid="1" transform="-1 0 0 0 1 0 0 0 1 50 0 0"/></components>'), '<item objectid="5" transform="1 0 0 0 1 0 0 0 1 100 100 3"/>'),
    '3D/Objects/a.model': doc(obj(1, meshXml(box(10, 4, 2))), ''),
  }), 'b.3mf');
  const b = boundsOf(turned.pieces[0].tris);
  assert.deepEqual([...b.min, ...b.max].map(Math.round), [96, 100, 3, 150, 110, 5]);
  assert.ok(Math.abs(volume(turned.pieces[0].tris) - 160) < 0.01, 'a mirrored part must not come out inside out');
});

test('a 3MF with several pieces lists them, and leaves out helper shapes', async () => {
  const m = await openModel(await zip({
    '3D/3dmodel.model': doc(obj(1, meshXml(box(10, 10, 10))) + obj(2, meshXml(box(5, 5, 5))) + obj(3, meshXml(box(40, 40, 40))) + obj(8, '<components><component objectid="1"/><component objectid="3"/></components>') + obj(9, '<components><component objectid="2"/></components>', 'name="Lid &amp; clip"') + '<object id="4" type="support">' + meshXml(box(9, 9, 9)) + '</object>',
      '<item objectid="8"/><item objectid="9" transform="1 0 0 0 1 0 0 0 1 20 0 0"/><item objectid="2" printable="0"/>'),
    'Metadata/model_settings.config': '<config><object id="8"><metadata key="name" value="Box.stl"/><part id="1" subtype="normal_part"><metadata key="name" value="inner"/></part><part id="3" subtype="support_blocker"></part></object></config>',
  }), 'set.3mf');
  assert.deepEqual(m.pieces.map((p) => p.name), ['Box', 'Lid & clip']);
  assert.deepEqual(m.pieces.map((p) => size(p.tris)), [[10, 10, 10], [5, 5, 5]]);
  assert.ok(m.together);
  assert.deepEqual(size(joinAll(m.pieces)), [25, 10, 10]);
});

test('a zip of models lists each one', async () => {
  const inner = await zip({ '3D/3dmodel.model': doc(obj(1, meshXml(box(7, 7, 7))), '<item objectid="1"/>') });
  const m = await openModel(await zip({ 'files/arm.stl': toStl(box(10, 5, 5)), 'files/leg.3mf': inner, '__MACOSX/._arm.stl': 'x', 'readme.txt': 'hi' }), 'all.zip');
  assert.deepEqual(m.pieces.map((p) => p.name), ['arm', 'leg']);
  assert.equal(m.together, false);
});

test('files it cannot open say why in plain words', async () => {
  const good = new Uint8Array(await zip({ '3D/3dmodel.model': doc(obj(1, meshXml(box(10, 10, 10))), '<item objectid="1"/>') }));
  const bad = good.slice(); bad.fill(255, 60, 120);
  const no = (b, n, re) => assert.rejects(openModel(b.buffer ?? b, n), re);
  await no(good.slice(0, 300), 'a.3mf', /downloading it again/);
  await no(bad, 'a.3mf', /damaged/);
  await no(new TextEncoder().encode('ISO-10303-21;'.padEnd(200)), 'stand.STEP', /STEP/);
  await no(new TextEncoder().encode('G28 '.repeat(50)), 'x.gcode', /already sliced/);
  await no(await zip({ 'stand.step': 'x' }), 'a.zip', /no STL, 3MF or OBJ/);
  await no(await zip({ '3D/3dmodel.model': doc(obj(1, '<components><component objectid="1"/></components>'), '<item objectid="1"/>') }), 'loop.3mf', /damaged/);
  await no(await zip({ '3D/3dmodel.model': doc(obj(1, '<mesh><vertices><vertex x="0" y="0" z="0"/></vertices><triangles><triangle v1="0" v2="1" v3="9"/></triangles></mesh>'), '<item objectid="1"/>') }), 'x.3mf', /damaged/);
});

// A block 10 wide, 20 deep and 30 tall, the way art programs write it: Y up, four corners to a face.
const objBlock = (f = (i) => `${i}/1/1`) => `# made by hand\nmtllib a.mtl\no Block\n${[[0, 0, 0], [10, 0, 0], [10, 0, -20], [0, 0, -20], [0, 30, 0], [10, 30, 0], [10, 30, -20], [0, 30, -20]].map((v) => `v ${v.join(' ')}`).join('\r\n')}\nvt 0 0\nvn 0 1 0\nusemtl red\n${[[1, 4, 3, 2], [5, 6, 7, 8], [1, 2, 6, 5], [2, 3, 7, 6], [3, 4, 8, 7], [4, 1, 5, 8]].map((q) => `f ${q.map(f).join(' ')}`).join('\n')}\n`;

test('an OBJ opens standing up and prints the same as the STL', async () => {
  const enc = (s) => new TextEncoder().encode(s).buffer;
  const want = slice(place((await openModel(toStl(box(10, 20, 30)), 'a.stl')).pieces[0].tris, 1, 50, 50));
  for (const f of [undefined, (i) => i, (i) => `${i}//1`, (i) => i - 9]) {
    const m = await openModel(enc(objBlock(f)), 'Block.OBJ');
    assert.equal(m.pieces[0].name, 'Block');
    assert.deepEqual(size(m.pieces[0].tris), [10, 20, 30]);
    const got = slice(place(m.pieces[0].tris, 1, 50, 50));
    assert.ok(Math.abs(got.grams - want.grams) < 0.01, `${got.grams} against ${want.grams}`);
  }
  const z = await openModel(await zip({ 'b/block.obj': objBlock(), 'b/a.mtl': 'x', 'b/a.png': 'x' }), 'b.zip');
  assert.deepEqual(z.pieces.map((p) => p.name), ['block']);
  await assert.rejects(openModel(enc('v 0 0 0\nv 1 0 0\nf 1 2 9\n'), 'a.obj'), /damaged/);
  await assert.rejects(openModel(enc('hello there'), 'a.obj'), /no solid model/);
});
