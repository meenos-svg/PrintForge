// Writes the moves. Positions and extrusion are absolute (G90, M82), as in the files that printed.

export class Writer {
  constructor(s, printer) {
    this.s = s;
    this.p = printer;
    this.out = [];
    this.x = 0; this.y = 0; this.z = 0;
    this.e = 0;
    this.f = 0;
    this.retracted = false;
    this.filament = 0;
    this.seconds = 0;
  }
  raw(...lines) { for (const l of lines) this.out.push(l); }

  #speed(v) { const f = Math.round(v * 60); if (f === this.f) return ''; this.f = f; return ` F${f}`; }
  // Corners slow the head down. This share of the acceleration time matched OrcaSlicer's estimate.
  #time(d, v) { this.seconds += d / v + (v * v * 0.2) / (v * this.s.acceleration); }

  retract() {
    if (this.retracted || !this.s.retract) return;
    this.e -= this.s.retract;
    this.out.push(`G1 E${num(this.e, 5)}${this.#speed(this.s.retractSpeed)}`);
    this.seconds += this.s.retract / this.s.retractSpeed;
    this.retracted = true;
  }
  #unretract() {
    if (!this.retracted) return;
    this.e += this.s.retract;
    this.out.push(`G1 E${num(this.e, 5)}${this.#speed(this.s.retractSpeed)}`);
    this.seconds += this.s.retract / this.s.retractSpeed;
    this.retracted = false;
  }
  zeroE() { this.out.push('G92 E0'); this.e = 0; }

  moveZ(z) {
    if (Math.abs(z - this.z) < 1e-4) return;
    this.out.push(`G1 Z${num(z, 3)}${this.#speed(this.p.zSpeed)}`);
    this.seconds += Math.abs(z - this.z) / this.p.zSpeed;
    this.z = z;
  }
  travel(x, y) {
    const d = Math.hypot(x - this.x, y - this.y);
    if (d < 0.005) return;
    if (d > this.s.retractMinTravel) this.retract();
    this.out.push(`G1 X${num(x, 3)} Y${num(y, 3)}${this.#speed(this.s.travelSpeed)}`);
    this.#time(d, this.s.travelSpeed);
    this.x = x; this.y = y;
  }
  extrude(x, y, perMm, v) {
    const d = Math.hypot(x - this.x, y - this.y);
    if (d < 0.005) return;
    this.#unretract();
    const e = d * perMm;
    this.e += e;
    this.filament += e;
    this.out.push(`G1 X${num(x, 3)} Y${num(y, 3)} E${num(this.e, 5)}${this.#speed(v)}`);
    this.#time(d, v);
    this.x = x; this.y = y;
  }
}

export function num(v, places) {
  const t = v.toFixed(places).replace(/\.?0+$/, '');
  return t === '-0' ? '0' : t;
}

/**
 * Reads a finished file back, line by line, and lists anything the printer couldn't take.
 * Every file goes through this before it can be saved.
 */
export function audit(gcode, printer) {
  const bad = [];
  const say = (m) => { if (!bad.includes(m)) bad.push(m); };
  let relative = false, x = 0, y = 0, z = 0, heated = false, homed = false, speed = 0, printing = false;
  const box = { minX: Infinity, maxX: -Infinity, minY: Infinity, maxY: -Infinity, maxZ: 0 };
  let topSpeed = 0;
  for (const line of gcode.split('\n')) {
    if (line.startsWith(';LAYER_CHANGE')) printing = true;
    const c = line.split(';')[0].trim();
    if (!c) continue;
    const word = c.split(/\s+/)[0];
    if (['M140', 'M190', 'M141', 'M191'].includes(word) && !(c === 'M140 S0' && printer.parkX)) say(`${word} asks for a heater this printer doesn't have`);
    if (word === 'M104' || word === 'M109') {
      const t = +/S(-?[\d.]+)/.exec(c)?.[1];
      if (!(t === 0 || (word === 'M104' && t === printer.preheat) || (t >= printer.minTemp && t <= printer.maxTemp))) say(`nozzle temperature ${t} is outside ${printer.minTemp}-${printer.maxTemp}`);
      if (word === 'M109') heated = true;
    }
    if (word === 'G28') homed = true;
    if (word === 'G90') relative = false;
    if (word === 'G91') relative = true;
    if (word !== 'G0' && word !== 'G1') continue;
    if (/NaN|Infinity|undefined/.test(c)) say('a move has a broken number');
    const get = (k) => { const m = new RegExp(`${k}(-?[\\d.]+)`).exec(c); return m ? +m[1] : null; };
    if (/F0*(\.0*)?$/.test(c)) say('a move has no speed');
    const nx = get('X'), ny = get('Y'), nz = get('Z'), e = get('E'), f = get('F');
    if (f) speed = f / 60;
    const kind = nx === null && ny === null ? (nz !== null ? 'z' : 'e') : e !== null ? 'print' : 'travel';
    // The Tina2C's own start raises its height limit to 15 mm/s and lets the printer hold the move to that.
    const lim = kind === 'z' ? (printing ? 10 : Math.max(10, printer.maxTravel)) : kind === 'travel' ? printer.maxTravel : printer.maxSpeed;
    if (speed > lim + 0.01) say(`speed ${speed} mm/s is too fast`);
    if (kind !== 'z') topSpeed = Math.max(topSpeed, speed);
    if (nx !== null) x = relative ? x + nx : nx;
    if (ny !== null) y = relative ? y + ny : ny;
    if (nz !== null) z = relative ? z + nz : nz;
    if (!homed) say('a move comes before homing');
    if (e !== null && e > 0 && !heated) say('plastic is pushed before the nozzle is hot');
    if ((nx !== null || ny !== null) && (x < (printing ? 0 : printer.parkX ?? 0) || x > printer.bedX || y < 0 || y > printer.bedY)) say('a move goes off the bed');
    if (z < 0 || z > printer.maxHeight + 5.01) say('a move goes too high or below the bed');
    box.minX = Math.min(box.minX, x); box.maxX = Math.max(box.maxX, x);
    box.minY = Math.min(box.minY, y); box.maxY = Math.max(box.maxY, y); box.maxZ = Math.max(box.maxZ, z);
  }
  if (!heated) say('the nozzle is never heated');
  if (!homed) say('the printer is never homed');
  if (!/M104 S0/.test(gcode)) say('the nozzle is never switched off');
  return { problems: bad, box, topSpeed };
}
