// Reads binary and text STL files into a flat Float32Array: 9 numbers per triangle, in mm.

export class StlError extends Error {}

export function parseStl(buffer) {
  const bytes = buffer.byteLength;
  if (bytes < 15) throw new StlError('That file is empty or too small to be a 3D model.');
  const view = new DataView(buffer);
  let tris = null;
  if (bytes >= 84) {
    const n = view.getUint32(80, true);
    // Some programs add a few bytes at the end, so accept a longer file but never a shorter one.
    if (n > 0 && 84 + n * 50 <= bytes && (84 + n * 50 === bytes || !looksLikeText(buffer))) tris = parseBinary(view, n);
  }
  if (!tris) tris = parseText(buffer);
  if (!tris || tris.length === 0) throw new StlError("That doesn't look like a 3D model. Pick a file ending in .stl, .3mf or .obj.");
  return tris;
}

function looksLikeText(buffer) {
  const head = new TextDecoder().decode(new Uint8Array(buffer, 0, Math.min(buffer.byteLength, 512)));
  return /^\s*solid/i.test(head) && /facet/i.test(head);
}

function parseBinary(view, n) {
  const out = new Float32Array(n * 9);
  let o = 0;
  for (let i = 0; i < n; i++) {
    const at = 84 + i * 50 + 12;
    let ok = true;
    for (let k = 0; k < 9; k++) {
      const v = view.getFloat32(at + k * 4, true);
      if (!Number.isFinite(v)) ok = false;
      out[o + k] = v;
    }
    if (ok) o += 9;
  }
  return out.slice(0, o);
}

function parseText(buffer) {
  const text = new TextDecoder().decode(buffer);
  if (!/facet/i.test(text.slice(0, 4096))) return null;
  const nums = [];
  const re = /vertex\s+(\S+)\s+(\S+)\s+(\S+)/gi;
  let m;
  while ((m = re.exec(text))) nums.push(+m[1], +m[2], +m[3]);
  if (nums.length % 9 !== 0 || nums.some((v) => !Number.isFinite(v))) return null;
  return new Float32Array(nums);
}

export function boundsOf(tris) {
  const min = [Infinity, Infinity, Infinity];
  const max = [-Infinity, -Infinity, -Infinity];
  for (let i = 0; i < tris.length; i += 3) {
    for (let k = 0; k < 3; k++) {
      const v = tris[i + k];
      if (v < min[k]) min[k] = v;
      if (v > max[k]) max[k] = v;
    }
  }
  return { min, max, size: [max[0] - min[0], max[1] - min[1], max[2] - min[2]] };
}

/** Quarter turn around one axis. */
export function rotate90(tris, axis) {
  const out = new Float32Array(tris.length);
  for (let i = 0; i < tris.length; i += 3) {
    const x = tris[i], y = tris[i + 1], z = tris[i + 2];
    if (axis === 'x') { out[i] = x; out[i + 1] = -z; out[i + 2] = y; }
    else if (axis === 'y') { out[i] = z; out[i + 1] = y; out[i + 2] = -x; }
    else { out[i] = -y; out[i + 1] = x; out[i + 2] = z; }
  }
  return out;
}

/** Scales the model, sets it on the bed and puts its middle at (cx, cy). */
export function place(tris, scale, cx, cy) {
  const b = boundsOf(tris);
  const mx = (b.min[0] + b.max[0]) / 2, my = (b.min[1] + b.max[1]) / 2, mz = b.min[2];
  const out = new Float32Array(tris.length);
  for (let i = 0; i < tris.length; i += 3) {
    out[i] = (tris[i] - mx) * scale + cx;
    out[i + 1] = (tris[i + 1] - my) * scale + cy;
    out[i + 2] = (tris[i + 2] - mz) * scale;
  }
  return out;
}
