import { slice, SliceError } from './slicer/slicer.js';
import { PRINTERS } from './slicer/printers.js';

self.onmessage = ({ data }) => {
  try {
    const printer = PRINTERS.find((p) => p.id === data.printer);
    const r = slice(data.tris, data.settings, { name: data.name, printer, onProgress: (p) => self.postMessage({ progress: p }) });
    self.postMessage({ result: r }, r.preview.map((l) => l.moves.buffer));
  } catch (e) {
    self.postMessage({ error: e.message, mine: e instanceof SliceError });
  }
};
