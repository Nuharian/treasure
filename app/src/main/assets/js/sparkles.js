/**
 * Petals and sparkles.
 *
 * Deliberately tiny: a few dozen particles on a 2D canvas, no blur, no
 * shadow, no per-particle gradient. This runs on anything.
 */

const PINKS = ['#FFB3D1', '#FF8FC0', '#FFD9E7', '#FFE9A8', '#FFFFFF'];

export class Sparkles {
  constructor(canvas, { count = 34 } = {}) {
    this.cv = canvas;
    this.cx = canvas.getContext('2d', { alpha: true });
    this.n = count;
    this.bits = [];
    this.resize();
    for (let i = 0; i < this.n; i++) this.bits.push(this._make(true));
  }

  resize() {
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    this.w = window.innerWidth;
    this.h = window.innerHeight;
    this.cv.width = Math.round(this.w * dpr);
    this.cv.height = Math.round(this.h * dpr);
    this.cv.style.width = this.w + 'px';
    this.cv.style.height = this.h + 'px';
    this.cx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }

  _make(anywhere) {
    const petal = Math.random() < 0.62;
    return {
      petal,
      x: Math.random() * this.w,
      y: anywhere ? Math.random() * this.h : -20,
      r: petal ? 4 + Math.random() * 5 : 1.6 + Math.random() * 2.2,
      vy: petal ? 14 + Math.random() * 22 : 6 + Math.random() * 12,
      sway: 10 + Math.random() * 26,
      phase: Math.random() * Math.PI * 2,
      spin: (Math.random() - 0.5) * 2.2,
      rot: Math.random() * Math.PI,
      col: PINKS[(Math.random() * PINKS.length) | 0],
      a: 0.35 + Math.random() * 0.5,
    };
  }

  frame(dt, t) {
    const cx = this.cx;
    cx.clearRect(0, 0, this.w, this.h);
    for (let i = 0; i < this.bits.length; i++) {
      const b = this.bits[i];
      b.y += b.vy * dt;
      b.rot += b.spin * dt;
      const x = b.x + Math.sin(t * 0.6 + b.phase) * b.sway;

      if (b.y - 20 > this.h) { this.bits[i] = this._make(false); continue; }

      cx.globalAlpha = b.a;
      cx.fillStyle = b.col;
      if (b.petal) {
        cx.save();
        cx.translate(x, b.y);
        cx.rotate(b.rot);
        cx.beginPath();
        cx.ellipse(0, 0, b.r, b.r * 0.58, 0, 0, Math.PI * 2);
        cx.fill();
        cx.restore();
      } else {
        // a four-pointed twinkle, drawn as two thin bars: cheaper than a path
        const s = b.r * (1.6 + 0.7 * Math.sin(t * 3 + b.phase));
        cx.fillRect(x - s, b.y - b.r * 0.28, s * 2, b.r * 0.56);
        cx.fillRect(x - b.r * 0.28, b.y - s, b.r * 0.56, s * 2);
      }
    }
    cx.globalAlpha = 1;
  }
}
