import { Viewer } from './viewer.js';
import { PRINTERS, LIMITS } from './slicer/printers.js';
import { parseStl, place, rotate90, boundsOf } from './slicer/stl.js';
import { checkFit, room, spreadOf, advise, timeRange } from './slicer/slicer.js';
import { openModel, joinAll } from './slicer/open.js';
import { saveGcode } from './save.js';
import { sendToPrinter, canSend } from './send.js';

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

// ---- Remembered settings ----
// Each printer keeps its own, so one printer's heat never lands on the other.
const KEEP = [...FIELDS.map(([k]) => k), 'raft'];
const key = () => (printer.id === 'k10' ? 'printforge.settings' : `printforge.settings.${printer.id}`);
function recall() {
  settings = { ...printer.defaults };
  try { const s = JSON.parse(localStorage.getItem(key())); if (s) for (const k of KEEP) if (Number.isFinite(s[k])) settings[k] = s[k]; } catch { /* storage may be off */ }
}
const remember = () => { try { localStorage.setItem(key(), JSON.stringify(Object.fromEntries(KEEP.map((k) => [k, settings[k]])))); localStorage.setItem('printforge.printer', printer.id); } catch { /* fine */ } };
try { printer = PRINTERS.find((p) => p.id === localStorage.getItem('printforge.printer')) ?? printer; } catch { /* fine */ }
recall();

for (const p of PRINTERS) $('printer').add(new Option(p.name, p.id));
$('printer').value = printer.id;
const view = new Viewer($('view'), printer);
$('printer').onchange = (e) => { printer = PRINTERS.find((p) => p.id === e.target.value); recall(); view.setPrinter(printer); showPrinter(); showSettings(); if (base) centre(); refresh(); };
function showPrinter() {
  fillGuide();
  $('after').replaceChildren(...[...printer.after, 'Stay close and watch the first layer. The nozzle is hot enough to burn.'].map((t) => Object.assign(document.createElement('li'), { textContent: t })));
  $('wifi').hidden = !printer.wifi;
  $('untested').hidden = !printer.untested;
  $('name').maxLength = printer.nameLength;
  $('name').value = shortName($('name').value);
}

// ---- The how-to ----
const guide = $('guide');
document.querySelectorAll('[data-guide]').forEach((b) => (b.onclick = () => { guide.showModal(); guide.querySelector('.guidebody').scrollTop = 0; }));
$('guideClose').onclick = $('guideDone').onclick = () => guide.close();
guide.onclick = (e) => { if (e.target === guide) guide.close(); }; // a click outside the box
function fillGuide() {
  const el = (tag, textContent) => Object.assign(document.createElement(tag), { textContent });
  guide.querySelector('[data-printer]').textContent = printer.name;
  for (const k of ['print', 'off']) guide.querySelector(`[data-list=${k}]`).replaceChildren(...printer.guide[k].map((t) => el('li', t)));
  guide.querySelector('[data-list=fixes]').replaceChildren(...[
    ['I need to stop it', printer.guide.stop],
    ["It won't stick to the bed", 'Stop the print. Wipe the bed clean once it is cool, then try again. Turning on "Print on a raft" helps too.'],
    ['Parts droop or look stringy', 'Something was printing in mid-air. Turn on Add supports, or tip the model so a different side is down.'],
    ['A thin part snapped off', 'Print it again with Thin parts set to Thicker or Chunky, or make the whole model bigger. Super glue fixes the broken one.'],
    ['The supports are hard to get off', 'Let it cool, then pull them sideways a bit at a time. Small pliers or nail clippers help. Watch your eyes, bits can fly.'],
    ['The card does not show up on the computer', 'Unplug the reader, push the card all the way into it, and plug it back in. Try another USB port if there is one.'],
    ['The printer does not see my file', 'Save it straight onto the card, not in a folder, and keep the name short with only letters and numbers.'],
  ].flatMap(([q, a]) => [el('dt', q), el('dd', a)]));
}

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
    info('Opening…');
    const m = await openModel(await f.arrayBuffer(), f.name);
    choose(m, f.name);
  } catch (e) { info(e.message, true); }
}
// ---- Files with several pieces ----
let model = null;
function choose(m, file) {
  model = { ...m, file };
  // All at once only if they fit side by side at full size. Otherwise start with the first.
  const r = room(printer, settings.raft), all = m.together ? boundsOf(joinAll(m.pieces)).size : null;
  const fits = all && all[0] <= r.x && all[1] <= r.y && all[2] <= r.z;
  $('piece').replaceChildren(...(m.together ? [new Option('all of them together', 'all')] : []), ...m.pieces.map((p, i) => new Option(p.name, i)));
  $('piece').value = fits ? 'all' : '0';
  showPiece();
}
function showPiece() {
  const v = $('piece').value, one = model.pieces[v];
  load(one ? one.tris : joinAll(model.pieces), model.pieces.length > 1 && one ? `${one.name}.stl` : model.file, { pieces: model.pieces.length });
}
$('piece').onchange = showPiece;
document.querySelectorAll('[data-sample]').forEach((b) => (b.onclick = async () => {
  try {
    if (b.dataset.sample === 'cube') return load(cube(10), 'cube.stl', { infill: 15 });
    if (b.dataset.sample === 'arms') return load(joinAll([[12, 10, 3, 0], [6, 6, 11, 3], [30, 6, 4, 14]].map(([w, d, h, z]) => ({ tris: block(w, d, h, z) }))), 'arms.stl', { infill: 15, supports: 1 });
    const r = await fetch('models/scraper.stl');
    if (!r.ok) throw new Error();
    load(parseStl(await r.arrayBuffer()), 'scraper.stl', { infill: 100, y: 75 });
  } catch { info("Couldn't load that sample. Check the internet and try again.", true); }
}));

const cube = (s) => block(s, s, s, 0);
/** A box standing on the middle, from height z up. */
function block(w, d, h, z) {
  const x = w / 2, y = d / 2, t = z + h, v = [[-x, -y, z], [x, -y, z], [x, y, z], [-x, y, z], [-x, -y, t], [x, -y, t], [x, y, t], [-x, y, t]], o = [];
  for (const [a, b, c, d] of [[0, 3, 2, 1], [4, 5, 6, 7], [0, 1, 5, 4], [1, 2, 6, 5], [2, 3, 7, 6], [3, 0, 4, 7]]) for (const i of [a, b, c, a, c, d]) o.push(...v[i]);
  return new Float32Array(o);
}

const TINY_TO = 60;
function load(tris, file, { infill, y, pieces = 1, supports = 0 } = {}) {
  $('pieceRow').hidden = pieces < 2;
  // These depend on the model, so a new one starts without them.
  settings.supports = supports; settings.thicken = 0; settings.fit = 0; showSettings();
  // Files from AI and game tools have no real size and land about 1 mm tall, so start those at one you can see.
  const long = Math.max(...boundsOf(tris).size), tiny = long > 0 && long < 3;
  base = tiny ? tris.map((v) => v * (TINY_TO / long)) : tris;
  name = file.replace(/\.[^.]*$/, '') || 'model';
  $('name').value = shortName(name);
  if (infill) { settings.infill = infill; showSettings(); }
  $('scale').value = 100;
  centre(y);
  const b = boundsOf(base).size;
  // A model far too big for the bed gets shrunk to fit, and the note says so.
  const r = room(printer, settings.raft, spreadOf(settings));
  const most = Math.min((r.x - 2) / b[0], (r.y - 2) / b[1], r.z / b[2]);
  let shrunk = false;
  if (most < 1) { $('scale').value = Math.max(10, Math.floor(most * 100)); shrunk = true; centre(); }
  $('empty').hidden = true;
  for (const id of ['fit', 'settings', 'go']) $(id).hidden = false;
  info(`${file.replace(/\.(stl|3mf|obj)$/i, '')}: ${(tris.length / 9).toLocaleString()} faces${tiny ? `. The file had no real size, so it's now ${TINY_TO} mm on its longest side. Use Size to change it.` : ''}${shrunk ? `. It was too big for the bed, so it's set to ${$('scale').value}%. Don't print it smaller if it has to fit something, like a phone.` : ''}`);
  refresh();
}
function info(text, bad) { const p = $('fileInfo'); p.hidden = false; p.textContent = text; p.style.color = bad ? 'var(--bad)' : ''; }

// ---- Placing it ----
function centre(y) { $('x').value = 50; $('y').value = y ?? (printer.bedY + printer.minPartY - printer.edgeMargin) / 2; }
$('centre').onclick = () => { centre(); refresh(); };
for (const id of ['scale', 'x', 'y']) $(id).oninput = refresh;
for (const [id, axis] of [['rx', 'x'], ['ry', 'y'], ['rz', 'z']]) $(id).onclick = () => { base = rotate90(base, axis); refresh(); };

function refresh() {
  if (!base) return;
  forget();
  const k = $('scale').value / 100;
  placed = place(base, k, +$('x').value, +$('y').value);
  const b = boundsOf(placed), misfit = checkFit(b, printer, settings.raft, spreadOf(settings));
  $('scaleNow').textContent = `${$('scale').value}%  ·  ${b.size.map((v) => v.toFixed(v < 10 ? 1 : 0)).join(' × ')} mm`;
  $('xNow').textContent = `${$('x').value} mm`; $('yNow').textContent = `${Math.round($('y').value)} mm`;
  view.setModel(placed, !!misfit);
  $('slice').disabled = !!misfit;
  notes(misfit ? [[misfit, true]] : advise(placed, settings).map((t) => [t]));
}
function notes(list) { $('notes').replaceChildren(...list.map(([t, bad]) => Object.assign(document.createElement('p'), { className: `note${bad ? ' bad' : ''}`, textContent: t }))); }

// ---- Settings ----
const ranges = [];
for (const [key, label, step] of FIELDS) {
  const range = () => LIMITS[key] ?? (key === 'temp' ? [printer.minTemp, printer.maxTemp] : [5, printer.maxSpeed]);
  const l = document.createElement('label');
  l.textContent = label;
  const i = Object.assign(document.createElement('input'), { type: 'number', id: `s-${key}`, step, inputMode: 'decimal' });
  i.onchange = () => { const [lo, hi] = range(); const v = i.valueAsNumber; settings[key] = Number.isFinite(v) ? Math.min(hi, Math.max(lo, v)) : printer.defaults[key]; showSettings(); refresh(); };
  l.append(i);
  ranges.push(() => { [i.min, i.max] = range(); });
  $('fields').append(l);
}
document.querySelectorAll('[data-infill]').forEach((b) => (b.onclick = () => { settings.infill = +b.dataset.infill; showSettings(); refresh(); }));
$('reset').onclick = () => { settings = { ...printer.defaults }; showSettings(); refresh(); };
$('supports').onchange = () => { settings.supports = $('supports').checked ? 1 : 0; showSettings(); refresh(); };
document.querySelectorAll('[data-thicken]').forEach((b) => (b.onclick = () => { settings.thicken = +b.dataset.thicken; showSettings(); refresh(); }));
document.querySelectorAll('[data-fit]').forEach((b) => (b.onclick = () => { settings.fit = +b.dataset.fit; showSettings(); refresh(); }));
$('raft').onchange = () => { settings.raft = $('raft').checked ? 1 : 0; showSettings(); refresh(); };
function showSettings() {
  ranges.forEach((f) => f());
  $('raft').checked = !!settings.raft;
  $('supports').checked = !!settings.supports;
  document.querySelectorAll('[data-thicken]').forEach((b) => b.setAttribute('aria-pressed', +b.dataset.thicken === settings.thicken));
  document.querySelectorAll('[data-fit]').forEach((b) => b.setAttribute('aria-pressed', +b.dataset.fit === settings.fit));
  for (const [k] of FIELDS) $(`s-${k}`).value = settings[k];
  document.querySelectorAll('[data-infill]').forEach((b) => b.setAttribute('aria-pressed', +b.dataset.infill === settings.infill));
  remember();
}
showPrinter();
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
  $('sendSaid').textContent = ''; $('sendSaid').className = 'info';
  $('progress').hidden = $('slice').hidden = true; $('slice').disabled = false;
  $('result').hidden = $('viewtabs').hidden = false;
  $('rTime').textContent = timeRange(r.seconds, printer); $('rGrams').textContent = `${r.grams.toFixed(1)} g`; $('rMetres').textContent = `${r.metres.toFixed(1)} m`;
  notes([...advise(placed, settings), ...(r.weak ? [`This has a thin post about ${r.weak.toFixed(0)} mm wide standing straight up, like the neck of a ball joint. It prints solid, but it can still snap. If you can, tip the part so the post lies flat.`] : [])].map((t) => [t]));
  view.setLayers(r.preview);
  $('layer').max = r.preview.length; $('layer').value = r.preview.length;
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
/** The K10 only reads names made of plain letters and numbers, and the Tina2C needs short ones. */
function shortName(s) { return s.normalize('NFKD').replace(/[^A-Za-z0-9]/g, '').slice(0, printer.nameLength) || 'model'; }
$('name').onchange = () => { $('name').value = shortName($('name').value); };
$('save').onclick = async () => {
  const file = `${shortName($('name').value)}.gcode`;
  try {
    const said = await saveGcode(file, result.gcode);
    if (said) notes([[said]]);
  } catch (e) { notes([[`Couldn't save it: ${e.message}`, true]]); }
};

const IP = 'printforge.ip';
try { $('ip').value = localStorage.getItem(IP) ?? ''; } catch { /* fine */ }
$('send').onclick = async () => {
  const file = `${shortName($('name').value)}.gcode`, text = result.gcode;
  const say = (t, bad) => { $('sendSaid').textContent = t; $('sendSaid').className = bad ? 'note bad' : 'info'; };
  if (!canSend()) return say("This browser can't reach the printer. Update Chrome, or use the card.", true);
  $('send').disabled = true;
  say('Sending. This can take a few minutes, so keep this open. If Chrome asks to find devices on your network, press Allow.');
  try {
    const sure = await sendToPrinter($('ip').value, file, text);
    try { localStorage.setItem(IP, $('ip').value.trim()); } catch { /* fine */ }
    const start = file.replace('.gcode', '').slice(0, 6).toUpperCase();
    // The Tina2C keeps the file list it read when it was switched on (seen on a real one, Dec 2026).
    const find = `Turn the printer off, wait 10 seconds and turn it back on, so it sees the new file. Then clear the bed, pick Print from TF, and choose the name starting with ${start}.`;
    say(sure ? `Sent. ${find}` : `Sent, if the printer's screen said the download was OK. ${find}`);
  } catch (e) { say(e.message, true); }
  $('send').disabled = false;
};

if ('serviceWorker' in navigator && location.protocol.startsWith('http')) navigator.serviceWorker.register('sw.js').catch(() => {});
