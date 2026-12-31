/**
 * Sound.
 *
 * The music is a file, not a synthesiser. It was composed offline and is
 * played back as one looping buffer, which is both far cheaper than
 * generating it on the phone and the only way I know to get a loop that
 * does not tick at the seam.
 *
 * The context is created once on a real tap and is then never suspended.
 * Suspending it is what makes some Android WebViews buzz: the thread that
 * fills the audio buffer stops while the device's output stream goes on
 * draining it, and a starved stream repeats its last buffer forever. To go
 * quiet, this fades the gain and stops the source instead.
 */

const MUSIC_LEVEL = 0.46;

export class Sound {
  constructor() {
    this.ok = false;
    this.started = false;
    this.awake = true;
    this.ctx = null;
    this.src = null;
    this.buf = null;
    this._blipAt = 0;
  }

  /** Must be called from inside a real user gesture. */
  async start() {
    if (this.started) return;
    this.started = true;
    const AC = window.AudioContext || window.webkitAudioContext;
    if (!AC) return;
    try {
      this.ctx = new AC();            // no options: see the note above
    } catch { return; }

    this.master = this.ctx.createGain();
    this.master.gain.value = 1;
    this.master.connect(this.ctx.destination);

    this.musicGain = this.ctx.createGain();
    this.musicGain.gain.value = 0.0001;
    this.musicGain.connect(this.master);

    this.sfxGain = this.ctx.createGain();
    this.sfxGain.gain.value = 0.5;
    this.sfxGain.connect(this.master);

    this.ok = true;
    if (this.ctx.state === 'suspended') { try { await this.ctx.resume(); } catch {} }

    try {
      const res = await fetch('audio/theme.ogg', { cache: 'force-cache' });
      if (!res.ok) return;
      this.buf = await this.ctx.decodeAudioData(await res.arrayBuffer());
      this._play();
    } catch { /* no music; the story still works */ }
  }

  _play() {
    if (!this.ok || !this.buf || !this.awake || this.src) return;
    const s = this.ctx.createBufferSource();
    s.buffer = this.buf;
    s.loop = true;
    s.connect(this.musicGain);
    s.start(0);
    this.src = s;
    const t = this.ctx.currentTime;
    this.musicGain.gain.cancelScheduledValues(t);
    this.musicGain.gain.setValueAtTime(0.0001, t);
    this.musicGain.gain.exponentialRampToValueAtTime(MUSIC_LEVEL, t + 2.6);
  }

  _stop() {
    if (!this.src) return;
    try { this.src.stop(); } catch {}
    try { this.src.disconnect(); } catch {}
    this.src = null;
  }

  /** Lift or lower the music under a moment that wants room. */
  duck(on) {
    if (!this.ok) return;
    const t = this.ctx.currentTime;
    this.musicGain.gain.cancelScheduledValues(t);
    this.musicGain.gain.setTargetAtTime(on ? MUSIC_LEVEL * 0.42 : MUSIC_LEVEL, t, 0.4);
  }

  _tone(freq, dur, level, type = 'sine', slide = 0) {
    if (!this.ok || !this.awake) return;
    const t = this.ctx.currentTime;
    const o = this.ctx.createOscillator();
    const g = this.ctx.createGain();
    o.type = type;
    o.frequency.setValueAtTime(freq, t);
    if (slide) o.frequency.exponentialRampToValueAtTime(freq * slide, t + dur);
    g.gain.setValueAtTime(0.0001, t);
    g.gain.exponentialRampToValueAtTime(level, t + 0.012);
    g.gain.exponentialRampToValueAtTime(0.0001, t + dur);
    o.connect(g); g.connect(this.sfxGain);
    o.start(t); o.stop(t + dur + 0.04);
  }

  /** The soft click under the typewriter. Rate-limited so it stays pleasant. */
  blip() {
    if (!this.ok) return;
    const now = this.ctx.currentTime;
    if (now - this._blipAt < 0.052) return;
    this._blipAt = now;
    this._tone(1180 + Math.random() * 170, 0.035, 0.035, 'triangle');
  }

  /** Advancing to the next line. */
  tap() { this._tone(660, 0.09, 0.075, 'sine', 1.5); }

  /** Something lovely just happened. */
  chime() {
    [784, 988, 1319].forEach((f, i) =>
      setTimeout(() => this._tone(f, 0.75, 0.085, 'sine'), i * 95));
  }

  suspend() {
    if (!this.ok) return;
    this.awake = false;
    const t = this.ctx.currentTime;
    try {
      this.master.gain.cancelScheduledValues(t);
      this.master.gain.setTargetAtTime(0.0001, t, 0.06);
    } catch {}
    clearTimeout(this._sleepT);
    this._sleepT = setTimeout(() => this._stop(), 420);
  }

  wake() {
    if (!this.ok) return;
    this.awake = true;
    clearTimeout(this._sleepT);
    if (this.ctx.state === 'suspended') this.ctx.resume().catch(() => {});
    this.master.gain.setTargetAtTime(1, this.ctx.currentTime, 0.25);
    if (!this.src) this._play();
  }
}
