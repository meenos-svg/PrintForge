// One entry per printer. To add one, copy K10 and change the numbers, then prove it with a small cube.

/**
 * The throwaway base under a print, copied from files that printed on a Tina2C (sliced by the maker's app).
 * z: top of the layer. out: how far the edge line sits outside the part. step: gap between lines.
 * perMm: filament pushed per mm of line.
 */
export const RAFT = [
  { z: 0.3, w: 0.8, out: 5.0, step: 1.47, perMm: 0.0918, angle: 90, speed: 20 },
  { z: 0.6, w: 0.6, out: 3.6, step: 0.81, perMm: 0.0668, angle: 135, speed: 30 },
  { z: 0.9, w: 0.4, out: 3.8, step: 0.355, perMm: 0.0419, angle: 45, speed: 35 },
  { z: 1.1, w: 0.4, out: 3.2, step: 0.355, perMm: 0.0419, angle: 135, speed: 35 },
];
/** How far a raft reaches past the part, and how high the part starts above the bed. */
export const RAFT_REACH = 5.4;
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
  raftGap: 0.22,
  nameLength: 20,
  priming: 18,
  slowest: 1.8, // a test cube worked out at 11 minutes took about 20 on the real printer, heating included
  startAt: [10, 3.5, 1],
  warmUp: 90,
  after: ['Eject the card and put it in the printer.', 'Clear the bed, then press the play button once.'],
  guide: {
    print: [
      'Put the card in the printer and make sure the bed is empty.',
      'Press the play button once. It heats up for a few minutes before it moves.',
      'It has no screen to pick from, so it prints the newest file on the card. To avoid mix-ups, delete old print files in the Files app before you save a new one.',
      'It draws two lines along the front first. That is normal.',
      'Watch the first layer. The lines should lie flat and stick.',
    ],
    off: ['Wait a few minutes for it to cool.', 'Slide a thin scraper flat under one corner and lift gently. Do not dig into the bed.', 'No scraper? Print one: press Bed scraper on the main page.'],
    stop: 'Hold the play button for 3 seconds to cancel. Pressing it once only pauses.',
  },
  nozzleDiameter: 0.4,
  filamentDiameter: 1.75,
  filamentDensity: 1.24,
  minTemp: 180,
  maxTemp: 230,
  maxSpeed: 40,
  maxTravel: 40,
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
    raft: 0,
    supports: 0,
    thicken: 0,
    fit: 0,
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

// Tina2C (HEPHI3D / Entina): start and end G-code, heat, speeds and raft are copied from files its own app
// made and printed (Dec 2026). A 10 mm test cube from this app came out clean the same month. It measures the bed (G29) and wipes the nozzle (G12) before every print.
export const TINA2C = {
  id: 'tina2c',
  wifi: true,
  name: 'Tina2C',
  bedX: 100,
  bedY: 100,
  maxHeight: 95,
  minPartY: 1,
  edgeMargin: 1,
  raftGap: 0.26,
  nameLength: 14, // its screen garbles names over 20 characters, ending included
  priming: 20,
  startAt: [-6, 0, 3],
  warmUp: 180,
  preheat: 150, // warm enough to measure the bed without dripping
  parkX: -6, // it heats and wipes the nozzle just off the left edge
  approachZ: 0.5,
  after: ['Eject the card and put it in the printer.', 'Clear the bed. On the printer, pick Print from TF, then this file.'],
  guide: {
    print: [
      'Put the card in the printer and make sure the bed is empty.',
      'On its screen pick Print from TF, then your file.',
      'It taps around the bed, heats up and wipes the nozzle first. That takes a few minutes.',
      'It prints a flat base, called a raft, before your model. That is normal.',
      'Watch the first layer. The lines should lie flat and stick.',
    ],
    off: ['Wait a few minutes for it to cool.', 'Take the black sheet off and bend it gently. The print pops loose.', 'Peel the flat base off the bottom, then put the sheet back.'],
    stop: 'Stop the print from the menu on its screen, or switch the printer off.',
  },
  nozzleDiameter: 0.4,
  filamentDiameter: 1.75,
  filamentDensity: 1.24,
  minTemp: 180,
  maxTemp: 230,
  maxSpeed: 50,
  maxTravel: 100,
  zSpeed: 5,
  firstLayerExtraTemp: 15,
  defaults: {
    layerHeight: 0.2,
    firstLayerHeight: 0.3,
    lineWidth: 0.42,
    firstLineWidth: 0.5,
    walls: 2,
    topLayers: 5,
    bottomLayers: 3,
    infill: 15,
    temp: 200,
    flow: 1.0,
    speed: 30,
    travelSpeed: 100,
    acceleration: 500,
    retract: 2,
    retractSpeed: 30,
    retractMinTravel: 1.5,
    fan: 100,
    minLayerSeconds: 6,
    minSpeed: 10,
    raft: 1,
    supports: 0,
    thicken: 0,
    fit: 0,
  },
  // The printer refuses a file that doesn't name it, so this goes first.
  header: ({ seconds, filament, temp, infill, layerHeight, min, max }) => [
    ';MachineType:TINA2C',
    `;TIME:${Math.round(seconds)}`,
    `;FilamentUsed:${filament.toFixed(1)}`,
    `;Extruder0Temperature:${temp}`,
    ';BedTemperature:0',
    `;InfillDensity:${infill}`,
    ...['X', 'Y', 'Z'].flatMap((a, i) => [`;MIN${a}:${min[i].toFixed(1)}`, `;MAX${a}:${max[i].toFixed(1)}`]),
    ';FilamentType:PLA',
    `;Layer height: ${layerHeight}`,
  ],
  startGcode: (temp) => [
    'M203 Z15',
    'M104 S150',
    'G28 Z',
    'G28 X Y',
    'G1 X55 Y55 F1000',
    'G29',
    'M107',
    'G90',
    'M82',
    'G1 X-6 Y0 F6000',
    'G1 Z0 F2000',
    `M109 S${temp}`,
    'G92 E0',
    'G1 E20 F200',
    'M400',
    'G92 E0',
    'G1 E-3 F1800',
    'G12',
    'G1 Z3',
    'M203 Z5',
    'G21',
    'G90',
    'M82',
    'G92 E0',
  ],
  // M140 S0 only says "bed off". It's in the maker's files, and unlike a real heat command it waits for nothing.
  endGcode: () => ['M104 S0', 'M140 S0', 'M107', 'G92 E0', 'G0 E-1 F300', 'G28 X', 'G28 Z F300', 'G1 Y60 F1000', 'M84'],
};

export const PRINTERS = [K10, TINA2C];

export const LIMITS = {
  layerHeight: [0.1, 0.3],
  walls: [1, 6],
  infill: [0, 100],
  flow: [0.8, 1.2],
  raft: [0, 1],
  supports: [0, 1],
  thicken: [0, 4],
  fit: [-0.4, 0.4],
};

/** Fills in defaults and keeps every number inside what the printer can take. */
export function cleanSettings(input = {}, printer = K10) {
  const s = { ...printer.defaults };
  for (const key of Object.keys(s)) {
    const v = Number(input[key]);
    if (input[key] !== undefined && input[key] !== '' && Number.isFinite(v)) s[key] = v;
  }
  const limits = { ...LIMITS, temp: [printer.minTemp, printer.maxTemp], speed: [5, printer.maxSpeed], travelSpeed: [5, printer.maxTravel] };
  for (const [key, [lo, hi]] of Object.entries(limits)) s[key] = Math.min(hi, Math.max(lo, s[key]));
  s.walls = Math.round(s.walls);
  s.temp = Math.round(s.temp);
  s.raft = Math.round(s.raft);
  s.supports = Math.round(s.supports);
  return s;
}
