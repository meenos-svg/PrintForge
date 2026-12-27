// Opens what people download: STL, 3MF, OBJ, and zips with any of them inside. A 3MF is a zip of XML.
import { parseStl } from './stl.js';
import { parseObj } from './obj.js';

const MOST = 600e6; // unpacked bytes, so a broken or hostile zip can't fill the memory
const TO_MM = { micron: 0.001, millimeter: 1, centimeter: 10, inch: 25.4, foot: 304.8, meter: 1000 };

/**
 * Returns { pieces: [{ name, tris }], together }. together: the pieces were laid out side by side by the
 * file's maker, so they can also be printed as one.
 */
export async function openModel(buffer, name = 'model.stl') {
  const b = new Uint8Array(buffer), ext = name.toLowerCase().match(/\.([a-z0-9]+)$/)?.[1] ?? '';
  const plain = name.replace(/\.[^.]*$/, '') || 'model';
  if (b[0] === 0x50 && b[1] === 0x4b) {
    const zip = readZip(buffer);
    if ([...zip.keys()].some((k) => /\.model$/i.test(k))) return open3mf(zip, plain);
    return openZip(zip);
  }
  const no = {
    step: 'STEP files are for design programs, and this app can\'t open them. Look for an STL, 3MF or OBJ on the same page.',
    gcode: 'That file is already sliced, and it may be for a different printer. Look for the STL or 3MF instead.',
    rar: 'This app can\'t open RAR files. Unpack it first, then open the STL or 3MF inside.',
  };
  no.stp = no.step; no.gco = no.gcode; no['7z'] = no.rar.replace('RAR', '7z');
  if (no[ext]) throw new Error(no[ext]);
  return { pieces: [{ name: plain, tris: ext === 'obj' ? parseObj(buffer) : parseStl(buffer) }], together: false };
}

// ---- Zip ----
function readZip(buffer) {
  const v = new DataView(buffer), files = new Map();
  let e = buffer.byteLength - 22;
  const stop = Math.max(0, e - 65535);
  while (e >= stop && v.getUint32(e, true) !== 0x06054b50) e--;
  if (e < stop || e < 0) throw new Error('That file is damaged or only partly downloaded. Try downloading it again.');
  let at = v.getUint32(e + 16, true), budget = MOST;
  for (let n = v.getUint16(e + 10, true); n > 0; n--) {
    if (at + 46 > buffer.byteLength || v.getUint32(at, true) !== 0x02014b50) throw new Error('That file is damaged. Try downloading it again.');
    const nameLen = v.getUint16(at + 28, true), path = new TextDecoder().decode(new Uint8Array(buffer, at + 46, nameLen));
    const entry = { locked: v.getUint16(at + 8, true) & 1, method: v.getUint16(at + 10, true), packed: v.getUint32(at + 20, true), size: v.getUint32(at + 24, true), start: v.getUint32(at + 42, true) };
    files.set(path, async () => {
      if (entry.locked) throw new Error('That file is locked with a password.');
      if (entry.packed === 0xffffffff || entry.size === 0xffffffff || (budget -= entry.size) < 0) throw new Error('That file is very big. Try a simpler version of the model.');
      const from = entry.start + 30 + v.getUint16(entry.start + 26, true) + v.getUint16(entry.start + 28, true);
      const raw = new Uint8Array(buffer, from, entry.packed);
      if (entry.method === 0) return raw.slice().buffer;
      if (entry.method !== 8) throw new Error('That file is packed in a way this app can\'t open.');
      return inflate(raw, entry.size);
    });
    at += 46 + nameLen + v.getUint16(at + 30, true) + v.getUint16(at + 32, true);
  }
  return files;
}

async function inflate(raw, size) {
  const out = new Uint8Array(size), reader = new Blob([raw]).stream().pipeThrough(new DecompressionStream('deflate-raw')).getReader();
  let n = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      if (n + value.length > size) throw new Error();
      out.set(value, n); n += value.length;
    }
  } catch { reader.cancel().catch(() => {}); n = -1; }
  if (n !== size) throw new Error('That file is damaged. Try downloading it again.');
  return out.buffer;
}

async function openZip(zip) {
  const pieces = [];
  let other = false;
  for (const [path, read] of zip) {
    const file = path.split('/').pop();
    if (!file || file.startsWith('.') || path.startsWith('__MACOSX')) continue;
    if (/\.(step|stp|gcode|gco)$/i.test(file)) other = true;
    if (!/\.(stl|3mf|obj)$/i.test(file)) continue;
    if (pieces.length >= 60) break;
    try {
      const m = await openModel(await read(), file);
      for (const p of m.pieces) pieces.push(m.pieces.length > 1 ? { ...p, name: `${file.replace(/\.[^.]*$/, '')}: ${p.name}` } : { ...p, name: file.replace(/\.[^.]*$/, '') });
    } catch (e) { if (!pieces.length && zip.size === 1) throw e; }
  }
  if (!pieces.length) throw new Error(other ? 'That zip has no STL, 3MF or OBJ in it, only kinds this app can\'t open.' : 'That zip has no STL, 3MF or OBJ in it.');
  return { pieces, together: false };
}

// ---- 3MF ----
const attrs = (s) => { const o = {}; for (const [, k, , a, b] of s.matchAll(/([\w:.-]+)\s*=\s*("([^"]*)"|'([^']*)')/g)) o[k.replace(/^.*:/, '')] = a ?? b; return o; };
const text = (s) => s.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&amp;/g, '&');
const ID = [1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0];
const matrix = (s) => { const m = s?.trim().split(/\s+/).map(Number); return m?.length === 12 && m.every(Number.isFinite) ? m : ID; };
/** a then b, both 4x3 with rows for x, y, z and the shift. */
const chain = (a, b) => { const o = []; for (let r = 0; r < 4; r++) for (let c = 0; c < 3; c++) o.push(a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c] + (r === 3 ? b[9 + c] : 0)); return o; };

/** Reads one .model file without building a page out of it, since these run to a million lines. */
function readModel(xml) {
  const doc = { unit: 1, objects: new Map(), items: [] };
  let obj = null, verts = null, tris = null;
  const tag = /<!--[\s\S]*?-->|<(\/?)(?:[\w.-]+:)?([\w.-]+)((?:"[^"]*"|'[^']*'|[^>"'])*)>/g;
  for (let m; (m = tag.exec(xml));) {
    const [, end, name, rest] = m;
    if (!name) continue;
    if (end) { if (name === 'object') obj = null; continue; }
    if (name === 'vertex') { const a = attrs(rest); verts?.push(+a.x, +a.y, +a.z); }
    else if (name === 'triangle') { const a = attrs(rest); tris?.push(+a.v1, +a.v2, +a.v3); }
    else if (name === 'model') doc.unit = TO_MM[attrs(rest).unit ?? 'millimeter'] ?? 1;
    else if (name === 'object') { const a = attrs(rest); obj = { name: text(a.name ?? ''), type: a.type ?? 'model', verts: null, tris: null, parts: [] }; doc.objects.set(a.id, obj); }
    else if (name === 'mesh' && obj) { verts = obj.verts = []; tris = obj.tris = []; }
    else if (name === 'component' && obj) { const a = attrs(rest); obj.parts.push({ id: a.objectid, path: a.path, m: matrix(a.transform) }); }
    else if (name === 'item') { const a = attrs(rest); if (a.printable !== '0') doc.items.push({ id: a.objectid, path: a.path, m: matrix(a.transform) }); }
  }
  return doc;
}

async function open3mf(zip, fallback) {
  const find = (p) => { const want = p.replace(/^\//, '').toLowerCase(); for (const [k, r] of zip) if (k.replace(/^\//, '').toLowerCase() === want) return r; return null; };
  const read = async (p) => { const r = find(p); return r ? new TextDecoder().decode(await r()) : null; };
  let root = '3D/3dmodel.model';
  for (const [, r] of ((await read('_rels/.rels')) ?? '').matchAll(/<Relationship\b([^>]*)>/g)) { const a = attrs(r); if (/3dmodel$/.test(a.Type ?? '') && a.Target) root = a.Target; }
  if (!find(root)) root = [...zip.keys()].find((k) => /\.model$/i.test(k));

  // Bambu and Orca files say here which shapes are only helpers, such as places to block supports.
  const skip = new Set(), called = new Map();
  let owner = null;
  for (const [, end, name, rest] of ((await read('Metadata/model_settings.config')) ?? '').matchAll(/<(\/?)([\w]+)([^>]*)>/g)) {
    const a = attrs(rest);
    if (name === 'object') owner = end ? null : a.id;
    else if (name === 'part' && !end) { if (a.subtype && a.subtype !== 'normal_part') skip.add(`${owner}/${a.id}`); owner = owner?.split('|')[0] + '|in'; }
    else if (name === 'metadata' && a.key === 'name' && owner && !owner.includes('|')) called.set(owner, text(a.value ?? ''));
    else if (name === 'part' && end) owner = owner?.split('|')[0];
  }

  const docs = new Map();
  const load = async (p) => { const k = p.replace(/^\//, '').toLowerCase(); if (!docs.has(k)) { const x = await read(p); if (x === null) throw new Error('Part of that 3MF is missing. Try downloading it again.'); docs.set(k, readModel(x)); } return docs.get(k); };
  let total = 0;
  const gather = async (path, id, m, out, depth, top) => {
    const doc = await load(path), o = doc.objects.get(id);
    if (!o || depth > 12) throw new Error('That 3MF is damaged. Try downloading it again.');
    if (o.type === 'support' || o.type === 'solidsupport' || o.type === 'other') return;
    if (o.tris?.length) { if ((total += o.tris.length / 3) > 4e6) throw new Error('That model is very detailed. Try a simpler version of it.'); out.push({ o, m }); }
    for (const c of o.parts) if (!(depth === 0 && skip.has(`${top}/${c.id}`))) await gather(c.path ?? path, c.id, chain(c.m, m), out, depth + 1, top);
  };
  const main = await load(root), pieces = [];
  const items = main.items.length ? main.items : [...main.objects.keys()].map((id) => ({ id, m: ID }));
  for (const it of items) {
    const found = [];
    await gather(it.path ?? root, it.id, it.m, found, 0, it.id);
    const tris = build(found, main.unit);
    if (tris.length) pieces.push({ name: called.get(it.id) || main.objects.get(it.id)?.name || '', tris });
  }
  if (!pieces.length) throw new Error('That 3MF has no model in it.');
  pieces.forEach((p, i) => { p.name = p.name.replace(/\.(stl|3mf|step|stp|obj)$/i, '') || (pieces.length > 1 ? `Piece ${i + 1}` : fallback); });
  return { pieces, together: pieces.length > 1 };
}

function build(found, unit) {
  const out = new Float32Array(found.reduce((s, f) => s + f.o.tris.length * 3, 0));
  let n = 0;
  for (const { o, m } of found) {
    const mirrored = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6]) < 0;
    for (let i = 0; i < o.tris.length; i += 3) for (const k of mirrored ? [0, 2, 1] : [0, 1, 2]) {
      const v = o.tris[i + k] * 3, x = o.verts[v], y = o.verts[v + 1], z = o.verts[v + 2];
      if (z === undefined) throw new Error('That 3MF is damaged. Try downloading it again.');
      for (let c = 0; c < 3; c++) out[n++] = (x * m[c] + y * m[3 + c] + z * m[6 + c] + m[9 + c]) * unit;
    }
  }
  return out;
}

export const joinAll = (pieces) => { const o = new Float32Array(pieces.reduce((s, p) => s + p.tris.length, 0)); let i = 0; for (const p of pieces) { o.set(p.tris, i); i += p.tris.length; } return o; };
