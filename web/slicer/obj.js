// Reads OBJ files: a text list of corners, then faces that point back at them by number.

/** Returns 9 numbers per triangle, stood up for printing. Colors and pictures are left out, a printer can't use them. */
export function parseObj(buffer) {
  let text = new TextDecoder().decode(buffer);
  if (text.includes('\\')) text = text.replace(/\\\r?\n/g, ' '); // long lines may be split over two
  const verts = [], out = [], face = [];
  for (let at = 0; at < text.length;) {
    let end = text.indexOf('\n', at);
    if (end < 0) end = text.length;
    const line = text.slice(at, end).trim();
    at = end + 1;
    if (line.startsWith('v') && /^v\s/.test(line)) {
      const p = line.split(/\s+/);
      verts.push(+p[1], +p[2], +p[3]);
    } else if (line.startsWith('f') && /^f\s/.test(line)) {
      const p = line.split('#')[0].trim().split(/\s+/), n = verts.length / 3;
      face.length = 0;
      for (let k = 1; k < p.length; k++) {
        const i = parseInt(p[k], 10), v = i < 0 ? n + i : i - 1; // numbers below zero count back from the newest corner
        if (!(v >= 0)) throw new Error('That OBJ is damaged. Try downloading it again.');
        face.push(v);
      }
      for (let k = 2; k < face.length; k++) out.push(face[0], face[k - 1], face[k]); // four corners or more get cut into triangles
      if (out.length > 12e6) throw new Error('That model is very detailed. Try a simpler version of it.');
    }
  }
  if (!out.length) throw new Error('That OBJ has no solid model in it.');
  // OBJ files nearly always have Y as up. Printers have Z as up, so without this everything lies on its back.
  const tris = new Float32Array(out.length * 3);
  let n = 0;
  for (const v of out) {
    const x = verts[v * 3], y = verts[v * 3 + 1], z = verts[v * 3 + 2];
    if (!Number.isFinite(x) || !Number.isFinite(y) || !Number.isFinite(z)) throw new Error('That OBJ is damaged. Try downloading it again.');
    tris[n++] = x; tris[n++] = -z; tris[n++] = y;
  }
  return tris;
}
