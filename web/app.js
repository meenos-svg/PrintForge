import { Viewer } from './viewer.js';
import { PRINTERS, PLANNED, LIMITS } from './slicer/printers.js';
import { parseStl, place, rotate90, boundsOf } from './slicer/stl.js';
import { checkFit, advise, formatTime } from './slicer/slicer.js';
import { saveGcode } from './save.js';

const $ = (id) => document.getElementById(id);
const FIELDS = [
  ['layerHeight', 'Layer height, mm', 0.05], ['walls', 'Walls', 1], ['infill', 'Fill, %', 5],
  ['temp', 'Nozzle, °C', 5], ['flow', 'Flow', 0.05], ['speed', 'Speed, mm/s', 5],
];

let printer = PRINTERS[0];
let base = null;      // the model as opened, only turned
let placed = null;    // the model where it sits on the bed
let name = 'model';
let settings = { ...printer.defaults };
let result = null;
let worker = null;
const view = new Viewer($('view'), printer);

// ---- Remembered settings ----
const KEY = 'printforge.settings';
try { const s = JSON.parse(localStorage.getItem(KEY)); if (s) for (const [k] of FIELDS) if (Number.isFinite(s[k])) settings[k] = s[k]; } catch { /* storage may be off */ }
const remember = () => { try { localStorage.setItem(KEY, JSON.stringify(Object.fromEntries(FIELDS.map(([k]) => [k, settings[k]])))); } catch { /* fine */ } };

for (const p of PRINTERS) $('printer').add(new Option(p.name, p.id));
for (const p of PLANNED) { const o = new Option(`${p.name} (not ready yet)`, p.id); o.disabled = true; $('printer').add(o); }
$('printer').onchange = (e) => { printer = PRINTERS.find((p) => p.id === e.target.value); settings = { ...printer.defaults }; view.setPrinter(printer); showSettings(); refresh(); };

// ---- Opening a model ----
$('open').onclick = () => $('file').click();
$('file').onchange = (e) => { const f = e.target.files[0]; e.target.value = ''; if (f) openFile(f); };
let depth = 0;
addEventListener('dragenter', (e) => { e.preventDefault(); depth++; $('drop').hidden = false; });
addEventListener('dragleave', () => { if (--depth <= 0) { depth = 0; $('drop').hidden = true; } });
addEventListener('dragover', (e) => e.preventDefault());
addEventListener('drop', (e) => { e.preventDefault(); depth = 0; $('drop').hidden = true; const f = e.dataTransfer.files[0]; if (f) openFile(f); });

async function openFile(f) {
  try {
    if (f.size > 150e6) throw new Error('That file is very big. Try a simpler version of the model.');
    load(parseStl(await f.arrayBuffer()), f.name);
  } catch (e) { info(e.message, true); }
}
document.querySelectorAll('[data-sample]').forEach((b) => (b.onclick = async () => {
  try {
    if (b.dataset.sample === 'cube') return load(cube(10), 'cube.stl', { infill: 15 });
    const r = await fetch('models/scraper.stl');
    if (!r.ok) throw new Error();
    load(parseStl(await r.arrayBuffer()), 'scraper.stl', { infill: 100, y: 75 });
  } catch { info("Couldn't load that sample. Check the internet and try again.", true); }
}));

function cube(s) {
  const v = [[0, 0, 0], [s, 0, 0], [s, s, 0], [0, s, 0], [0, 0, s], [s, 0, s], [s, s, s], [0, s, s]], o = [];
  for (const [a, b, c, d] of [[0, 3, 2, 1], [4, 5, 6, 7], [0, 1, 5, 4], [1, 2, 6, 5], [2, 3, 7, 6], [3, 0, 4, 7]]) for (const i of [a, b, c, a, c, d]) o.push(...v[i]);
  return new Float32Array(o);
}

function load(tris, file, { infill, y } = {}) {
  base = tris;
  name = file.replace(/\.[^.]*$/, '') || 'model';
  $('name').value = shortName(name);
  if (infill) { settings.infill = infill; showSettings(); }
  $('scale').value = 100;
  centre(y);
  const b = boundsOf(base).size;
  // A model far too big for the bed gets shrunk to fit, and the note says so.
  const most = Math.min((printer.bedX - 4) / b[0], (printer.bedY - printer.minPartY - 4) / b[1], printer.maxHeight / b[2]);
  let shrunk = false;
  if (most < 1) { $('scale').value = Math.max(10, Math.floor(most * 100)); shrunk = true; centre(); }
  $('empty').hidden = true;
  for (const id of ['fit', 'settings', 'go']) $(id).hidden = false;
  info(`${file}: ${(tris.length / 9).toLocaleString()} faces${shrunk ? `. It was too big for the bed, so it's set to ${$('scale').value}%.` : ''}`);
  refresh();
}
function info(text, bad) { const p = $('fileInfo'); p.hidden = false; p.textContent = text; p.style.color = bad ? 'var(--bad)' : ''; }

// ---- Placing it ----
function centre(y) { $('x').value = 50; $('y').value = y ?? (printer.bedY + printer.minPartY) / 2; }
$('centre').onclick = () => { centre(); refresh(); };
for (const id of ['scale', 'x', 'y']) $(id).oninput = refresh;
for (const [id, axis] of [['rx', 'x'], ['ry', 'y'], ['rz', 'z']]) $(id).onclick = () => { base = rotate90(base, axis); refresh(); };

function refresh() {
  if (!base) return;
  forget();
  const k = $('scale').value / 100;
  placed = place(base, k, +$('x').value, +$('y').value);
  const b = boundsOf(placed), misfit = checkFit(b, printer);
  $('scaleNow').textContent = `${$('scale').value}%  ·  ${b.size.map((v) => v.toFixed(v < 10 ? 1 : 0)).join(' × ')} mm`;
  $('xNow').textContent = `${$('x').value} mm`; $('yNow').textContent = `${Math.round($('y').value)} mm`;
  view.setModel(placed, !!misfit);
  $('slice').disabled = !!misfit;
  notes(misfit ? [[misfit, true]] : advise(placed).map((t) => [t]));
}
function notes(list) { $('notes').replaceChildren(...list.map(([t, bad]) => Object.assign(document.createElement('p'), { className: `note${bad ? ' bad' : ''}`, textContent: t }))); }

// ---- Settings ----
for (const [key, label, step] of FIELDS) {
  const [lo, hi] = LIMITS[key] ?? (key === 'temp' ? [printer.minTemp, printer.maxTemp] : [5, printer.maxSpeed]);
  const l = document.createElement('label');
  l.textContent = label;
  const i = Object.assign(document.createElement('input'), { type: 'number', id: `s-${key}`, min: lo, max: hi, step, inputMode: 'decimal' });
  i.onchange = () => { const v = i.valueAsNumber; settings[key] = Number.isFinite(v) ? Math.min(hi, Math.max(lo, v)) : printer.defaults[key]; showSettings(); refresh(); };
  l.append(i);
  $('fields').append(l);
}
document.querySelectorAll('[data-infill]').forEach((b) => (b.onclick = () => { settings.infill = +b.dataset.infill; showSettings(); refresh(); }));
$('reset').onclick = () => { settings = { ...printer.defaults }; showSettings(); refresh(); };
function showSettings() {
  for (const [k] of FIELDS) $(`s-${k}`).value = settings[k];
  document.querySelectorAll('[data-infill]').forEach((b) => b.setAttribute('aria-pressed', +b.dataset.infill === settings.infill));
  remember();
}
showSettings();

// ---- Slicing ----
/** Any change makes the old slice wrong, so it is thrown away. */
function forget() {
  worker?.terminate(); worker = null; result = null;
  $('result').hidden = $('progress').hidden = $('viewtabs').hidden = true;
  $('slice').hidden = false; $('slice').textContent = 'Slice it';
  show('model');
}
$('slice').onclick = () => {
  forget();
  $('slice').disabled = true; $('slice').textContent = 'Slicing…';
  $('progress').hidden = false; $('progress').value = 0;
  const fail = (m, mine) => { $('progress').hidden = true; $('slice').disabled = false; $('slice').textContent = 'Try again'; notes([[mine ? m : `Something went wrong and no file was made. ${m}`, true]]); };
  worker = new Worker(new URL('./worker.js', import.meta.url), { type: 'module' });
  worker.onerror = (e) => fail(e.message || 'The slicer could not start.');
  worker.onmessage = ({ data }) => {
    if (data.progress !== undefined) { $('progress').value = data.progress; return; }
    worker.terminate(); worker = null;
    if (data.error) return fail(data.error, data.mine);
    done(data.result);
  };
  worker.postMessage({ tris: placed, settings, name, printer: printer.id });
};
function done(r) {
  result = r;
  $('progress').hidden = $('slice').hidden = true; $('slice').disabled = false;
  $('result').hidden = $('viewtabs').hidden = false;
  $('rTime').textContent = formatTime(r.seconds); $('rGrams').textContent = `${r.grams.toFixed(1)} g`; $('rMetres').textContent = `${r.metres.toFixed(1)} m`;
  view.setLayers(r.preview);
  $('layer').max = $('layer').value = r.preview.length;
  show('layers');
  $('save').scrollIntoView({ block: 'nearest', behavior: 'smooth' });
}

// ---- Model or layers ----
function show(mode) {
  $('showModel').setAttribute('aria-pressed', mode === 'model'); $('showLayers').setAttribute('aria-pressed', mode === 'layers');
  $('layers').hidden = mode !== 'layers';
  const n = +$('layer').value;
  $('layerNow').textContent = result ? `${n} of ${result.preview.length}, ${result.preview[n - 1].z.toFixed(1)} mm up` : '';
  view.show(mode, n);
}
$('showModel').onclick = () => show('model');
$('showLayers').onclick = () => show('layers');
$('layer').oninput = () => show('layers');

// ---- Saving ----
/** The K10 only reads names made of plain letters and numbers. */
function shortName(s) { return s.normalize('NFKD').replace(/[^A-Za-z0-9]/g, '').slice(0, 20) || 'model'; }
$('name').onchange = () => { $('name').value = shortName($('name').value); };
$('save').onclick = async () => {
  const file = `${shortName($('name').value)}.gcode`;
  try {
    const said = await saveGcode(file, result.gcode);
    if (said) notes([[said]]);
  } catch (e) { notes([[`Couldn't save it: ${e.message}`, true]]); }
};

if ('serviceWorker' in navigator && location.protocol.startsWith('http')) navigator.serviceWorker.register('sw.js').catch(() => {});
