// One entry per printer. To add one, copy K10 and change the numbers, then prove it with a small cube.
//
// K10: these are the values that printed the first test cube and the bed scraper (sliced in
// OrcaSlicer, Dec 2026). Its start and end G-code is the same text those prints used.

export const K10 = {
  id: 'k10',
  name: 'EasyThreed K10',
  bedX: 100,
  bedY: 100,
  // The end G-code lifts 5 mm after the last layer, so stay 5 mm under the 100 mm limit.
  maxHeight: 95,
  // The two priming lines run along the front at Y 2 and Y 3.5. Parts stay behind them.
  minPartY: 5,
  edgeMargin: 1,
  nozzleDiameter: 0.4,
  filamentDiameter: 1.75,
  filamentDensity: 1.24,
  minTemp: 180,
  maxTemp: 230,
  maxSpeed: 40,
  zSpeed: 5,
  defaults: {
    layerHeight: 0.2,
    firstLayerHeight: 0.3,
    lineWidth: 0.4,
    firstLineWidth: 0.5,
    walls: 3,
    topLayers: 4,
    bottomLayers: 3,
    infill: 15,
    temp: 215,
    flow: 1.0,
    speed: 20,
    travelSpeed: 40,
    acceleration: 500,
    retract: 4.5,
    retractSpeed: 40,
    retractMinTravel: 1.5,
    fan: 100,
    minLayerSeconds: 8,
    minSpeed: 10,
  },
  // No heated bed. Never add M140 or M190: it would wait forever for heat that never comes.
  startGcode: (temp) => [
    'G90',
    'M82',
    `M104 S${temp}`,
    'G28',
    `M109 S${temp}`,
    'G92 E0',
    'G1 X10 Y2 Z0.3 F1200',
    'G1 X90 Y2 E9 F600',
    'G1 X90 Y3.5 F1200',
    'G1 X10 Y3.5 E18 F600',
    'G92 E0',
    'G1 Z1.0 F600',
  ],
  endGcode: () => [
    'G91',
    'G1 E-1 F300',
    'G1 Z5 F600',
    'G90',
    'M104 S0',
    'M107',
    'G1 X0 Y95 F2000',
    'M84',
  ],
};

// The Tina2C (HEPHI3D / Entina) is next: 100 mm cube, no heated bed, 245 C nozzle, and it probes the bed
// before each print. Its start G-code has to come from a file that already prints on one, so it stays
// switched off until then.
export const PRINTERS = [K10];
export const PLANNED = [{ id: 'tina2c', name: 'Tina2C' }];

export const LIMITS = {
  layerHeight: [0.1, 0.3],
  walls: [1, 6],
  infill: [0, 100],
  flow: [0.8, 1.2],
};

/** Fills in defaults and keeps every number inside what the printer can take. */
export function cleanSettings(input = {}, printer = K10) {
  const s = { ...printer.defaults };
  for (const key of Object.keys(s)) {
    const v = Number(input[key]);
    if (input[key] !== undefined && input[key] !== '' && Number.isFinite(v)) s[key] = v;
  }
  const limits = { ...LIMITS, temp: [printer.minTemp, printer.maxTemp], speed: [5, printer.maxSpeed], travelSpeed: [5, printer.maxSpeed] };
  for (const [key, [lo, hi]] of Object.entries(limits)) s[key] = Math.min(hi, Math.max(lo, s[key]));
  s.walls = Math.round(s.walls);
  s.temp = Math.round(s.temp);
  return s;
}
