// Draws the bed, the model and the sliced layers with plain WebGL. No libraries, so it works offline.

const VS = `attribute vec3 p;attribute vec3 c;uniform mat4 m;varying vec3 col;varying vec3 w;void main(){col=c;w=p;gl_Position=m*vec4(p,1.);}`;
const FS = `#extension GL_OES_standard_derivatives:enable
precision highp float;varying vec3 col;varying vec3 w;uniform float shade;void main(){vec3 k=col;if(shade>.5){vec3 n=normalize(cross(dFdx(w),dFdy(w)));float d=.42+.5*max(dot(n,normalize(vec3(-.4,-.6,.9))),0.)+.18*max(dot(n,normalize(vec3(.8,.3,.2))),0.);k*=d;}gl_FragColor=vec4(k,1.);}`;

const COLORS = [[1, 0.42, 0.17], [0.96, 0.69, 0.25], [0.22, 0.74, 0.97], [0.55, 0.66, 0.8], [0.45, 0.5, 0.45], [0.36, 0.62, 0.45]];

export class Viewer {
  constructor(canvas, printer) {
    this.canvas = canvas;
    this.yaw = -0.6; this.pitch = 0.62; this.zoom = 1;
    const gl = (this.gl = canvas.getContext('webgl', { antialias: true, alpha: true }));
    if (!gl) return;
    gl.getExtension('OES_standard_derivatives');
    const prog = gl.createProgram();
    for (const [type, src] of [[gl.VERTEX_SHADER, VS], [gl.FRAGMENT_SHADER, FS]]) { const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s); gl.attachShader(prog, s); }
    gl.linkProgram(prog); gl.useProgram(prog);
    this.u = { m: gl.getUniformLocation(prog, 'm'), shade: gl.getUniformLocation(prog, 'shade') };
    this.a = { p: gl.getAttribLocation(prog, 'p'), c: gl.getAttribLocation(prog, 'c') };
    gl.enable(gl.DEPTH_TEST);
    this.sets = {};
    this.setPrinter(printer);
    this.#controls();
    new ResizeObserver(() => this.draw()).observe(canvas);
  }

  setPrinter(p) { this.printer = p; this.#upload('bed', this.#bed(p), 'LINES'); this.draw(); }

  setModel(tris, bad) {
    if (!this.gl) return;
    const c = bad ? [0.96, 0.25, 0.37] : [1, 0.42, 0.17];
    const v = tris ? new Float32Array(tris.length * 2) : new Float32Array(0);
    for (let i = 0, o = 0; tris && i < tris.length; i += 3) { v[o++] = tris[i]; v[o++] = tris[i + 1]; v[o++] = tris[i + 2]; v[o++] = c[0]; v[o++] = c[1]; v[o++] = c[2]; }
    this.#upload('model', v, 'TRIANGLES');
    this.draw();
  }

  /** Layers are uploaded once, end to end, so moving the slider only changes how much is drawn. */
  setLayers(preview) {
    if (!this.gl) return;
    this.ends = [0];
    let n = 0;
    for (const l of preview) { n += (l.moves.length / 5) * 2; this.ends.push(n); }
    const v = new Float32Array(n * 6);
    let o = 0;
    for (const l of preview) for (let i = 0; i < l.moves.length; i += 5) {
      const c = COLORS[l.moves[i + 4]];
      for (const k of [0, 2]) { v[o++] = l.moves[i + k]; v[o++] = l.moves[i + k + 1]; v[o++] = l.z; v[o++] = c[0]; v[o++] = c[1]; v[o++] = c[2]; }
    }
    this.#upload('layers', v, 'LINES');
    this.upto = preview.length;
  }

  show(mode, upto) { this.mode = mode; if (upto) this.upto = upto; this.draw(); }

  #bed(p) {
    const v = [], add = (a, b, c) => v.push(...a, ...c, ...b, ...c);
    for (let i = 0; i <= 10; i++) {
      const k = i % 5 === 0 ? [0.32, 0.45, 0.58] : [0.17, 0.23, 0.31], x = (i * p.bedX) / 10, y = (i * p.bedY) / 10;
      add([x, 0, -0.05], [x, p.bedY, -0.05], k); add([0, y, -0.05], [p.bedX, y, -0.05], k);
    }
    const c = [0.22, 0.74, 0.97];
    if (!this.printer.parkX) { add([10, 2, 0], [90, 2, 0], c); add([10, 3.5, 0], [90, 3.5, 0], c); } // where the starting lines go
    return new Float32Array(v);
  }

  #upload(name, data, kind) {
    const gl = this.gl;
    if (!gl) return;
    const s = (this.sets[name] ??= { buf: gl.createBuffer() });
    gl.bindBuffer(gl.ARRAY_BUFFER, s.buf);
    gl.bufferData(gl.ARRAY_BUFFER, data, gl.STATIC_DRAW);
    s.n = data.length / 6; s.kind = kind;
  }

  draw() {
    if (!this.gl || this.waiting) return;
    this.waiting = true;
    requestAnimationFrame(() => { this.waiting = false; this.#paint(); });
  }

  #paint() {
    const { gl, canvas } = this;
    const r = Math.min(devicePixelRatio || 1, 2), w = Math.round(canvas.clientWidth * r), h = Math.round(canvas.clientHeight * r);
    if (!w || !h) return;
    if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
    gl.viewport(0, 0, w, h);
    gl.clearColor(0, 0, 0, 0);
    gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
    gl.uniformMatrix4fv(this.u.m, false, this.#matrix(w / h));
    const one = (name, shade, from, to) => {
      const s = this.sets[name];
      if (!s || !s.n || to <= from) return;
      gl.bindBuffer(gl.ARRAY_BUFFER, s.buf);
      for (const [at, off] of [[this.a.p, 0], [this.a.c, 12]]) { gl.enableVertexAttribArray(at); gl.vertexAttribPointer(at, 3, gl.FLOAT, false, 24, off); }
      gl.uniform1f(this.u.shade, shade);
      gl.drawArrays(gl[s.kind], from, to - from);
    };
    one('bed', 0, 0, this.sets.bed.n);
    if (this.mode === 'layers' && this.ends) one('layers', 0, 0, this.ends[this.upto]);
    else if (this.sets.model) one('model', 1, 0, this.sets.model.n);
  }

  #matrix(aspect) {
    const p = this.printer, f = 1 / Math.tan(0.36), reach = (175 / this.zoom) * Math.max(1, 1.12 / aspect);
    const cp = Math.cos(this.pitch), sp = Math.sin(this.pitch), cy = Math.cos(this.yaw), sy = Math.sin(this.yaw);
    const c = [p.bedX / 2, p.bedY / 2, 14];
    const back = [sy * cp, -cy * cp, sp], right = [cy, sy, 0];
    const up = [back[1] * right[2] - back[2] * right[1], back[2] * right[0] - back[0] * right[2], back[0] * right[1] - back[1] * right[0]];
    const eye = c.map((v, i) => v + back[i] * reach * 1.25);
    const dot = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    const near = 5, far = 1500, A = (far + near) / (near - far), B = (2 * far * near) / (near - far);
    const R = [...right, -dot(right, eye)], U = [...up, -dot(up, eye)], K = [...back, -dot(back, eye)];
    const m = new Float32Array(16);
    for (let i = 0; i < 4; i++) { m[i * 4] = (R[i] * f) / aspect; m[i * 4 + 1] = U[i] * f; m[i * 4 + 2] = K[i] * A + (i === 3 ? B : 0); m[i * 4 + 3] = -K[i]; }
    return m;
  }

  #controls() {
    const el = this.canvas, pts = new Map();
    let gap = 0;
    const turn = (dx, dy) => { this.yaw -= dx * 0.008; this.pitch = Math.min(1.55, Math.max(0.05, this.pitch + dy * 0.008)); this.draw(); };
    const zoom = (k) => { this.zoom = Math.min(6, Math.max(0.5, this.zoom * k)); this.draw(); };
    el.addEventListener('pointerdown', (e) => { el.setPointerCapture(e.pointerId); pts.set(e.pointerId, [e.clientX, e.clientY]); gap = 0; });
    el.addEventListener('pointermove', (e) => {
      const was = pts.get(e.pointerId);
      if (!was) return;
      pts.set(e.pointerId, [e.clientX, e.clientY]);
      if (pts.size === 1) turn(e.clientX - was[0], e.clientY - was[1]);
      else { const [a, b] = [...pts.values()], d = Math.hypot(a[0] - b[0], a[1] - b[1]); if (gap) zoom(d / gap); gap = d; }
    });
    for (const n of ['pointerup', 'pointercancel']) el.addEventListener(n, (e) => { pts.delete(e.pointerId); gap = 0; });
    el.addEventListener('wheel', (e) => { e.preventDefault(); zoom(Math.exp(-e.deltaY * 0.0015)); }, { passive: false });
    el.addEventListener('keydown', (e) => {
      const k = { ArrowLeft: [-20, 0], ArrowRight: [20, 0], ArrowUp: [0, -20], ArrowDown: [0, 20] }[e.key];
      if (k) { e.preventDefault(); turn(...k); } else if (e.key === '+' || e.key === '=') zoom(1.15); else if (e.key === '-') zoom(0.87);
    });
  }
}
