# PrintForge Web

Open an STL, fit it on the bed, slice it, save the file to the card. Runs in any browser, installs as an app, and works offline after the first visit.

No build step and no packages: these files are the app.

## Try it

```
cd web
python3 -m http.server 8080
```

Then open http://localhost:8080

## Test it

```
cd web
npm test
```

## Put it online

`.github/workflows/web-deploy.yml` puts this folder on GitHub Pages each time `main` changes, if the tests pass. Turn it on once: repo **Settings > Pages > Source: GitHub Actions**. On a free plan the repo has to be public.

When you change a file, raise the number in `STORE` at the top of `sw.js`, so installed copies clear the old one.

## What's where

| File | What it does |
|---|---|
| `slicer/printers.js` | Each printer's size, limits, settings, start and end G-code |
| `slicer/region.js` | Cuts the model into layers and finds wall lines and fill lines |
| `slicer/slicer.js` | Puts a whole print together |
| `slicer/gcode.js` | Writes the moves, then checks the finished file against the printer's limits |
| `slicer/stl.js` | Reads, turns, scales and places models |
| `app.js`, `viewer.js`, `save.js` | The page, the 3D view, saving |

## Not in yet

- Supports
- Filling the hairline gap that can be left inside walls under about 2.5 mm thick
- A real print on the Tina2C. Its heat, start, end and raft are copied from files its own app printed, but PrintForge hasn't printed on one yet
- The part maker and AI from the Android app
