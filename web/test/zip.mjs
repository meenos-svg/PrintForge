// Makes small zips for the tests, packed or stored.
export async function zip(files, { pack = true } = {}) {
  const enc = new TextEncoder(), parts = [], dir = [];
  let at = 0;
  for (const [name, body] of Object.entries(files)) {
    const n = enc.encode(name), raw = typeof body === 'string' ? enc.encode(body) : new Uint8Array(body);
    const data = pack ? new Uint8Array(await new Response(new Blob([raw]).stream().pipeThrough(new CompressionStream('deflate-raw'))).arrayBuffer()) : raw;
    const h = new DataView(new ArrayBuffer(30)), c = new DataView(new ArrayBuffer(46)), m = pack ? 8 : 0;
    h.setUint32(0, 0x04034b50, true); h.setUint16(8, m, true); h.setUint32(18, data.length, true); h.setUint32(22, raw.length, true); h.setUint16(26, n.length, true);
    c.setUint32(0, 0x02014b50, true); c.setUint16(10, m, true); c.setUint32(20, data.length, true); c.setUint32(24, raw.length, true); c.setUint16(28, n.length, true); c.setUint32(42, at, true);
    parts.push(new Uint8Array(h.buffer), n, data); dir.push(new Uint8Array(c.buffer), n);
    at += 30 + n.length + data.length;
  }
  const size = dir.reduce((s, d) => s + d.length, 0), e = new DataView(new ArrayBuffer(22));
  e.setUint32(0, 0x06054b50, true); e.setUint16(10, dir.length / 2, true); e.setUint32(12, size, true); e.setUint32(16, at, true);
  return new Blob([...parts, ...dir, new Uint8Array(e.buffer)]).arrayBuffer();
}
export const meshXml = (tris) => {
  const v = [], t = [];
  for (let i = 0; i < tris.length; i += 3) v.push(`<vertex x="${tris[i]}" y="${tris[i + 1]}" z="${tris[i + 2]}"/>`);
  for (let i = 0; i < tris.length / 3; i += 3) t.push(`<triangle v1="${i}" v2="${i + 1}" v3="${i + 2}"/>`);
  return `<mesh><vertices>${v.join('')}</vertices><triangles>${t.join('')}</triangles></mesh>`;
};
