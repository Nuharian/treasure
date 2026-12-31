/**
 * Treasure — the engine.
 *
 * Reads story.txt, plays it one beat at a time, and gets out of the way.
 * The person taps to advance; tapping while a line is still typing finishes
 * that line instead, which is what everybody expects a visual novel to do.
 */

import { parse } from './story.js';
import { Sparkles } from './sparkles.js';
import { Sound } from './audio.js';

const $ = (id) => document.getElementById(id);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * Rejects if the promise has not settled in time. getUserMedia on a device
 * with no usable camera can hang rather than fail, and nothing in this app
 * is worth freezing the story over.
 */
function withTimeout(p, ms) {
  let done = false;
  return Promise.race([
    p.then((v) => { done = true; return v; }),
    new Promise((_, rej) => setTimeout(() => {
      if (!done) rej(new Error('timeout'));
    }, ms)),
  ]);
}

/** On a desktop browser there is no bridge; stub it so testing still works. */
const Native = window.Android || {
  hasCamera: () => true,
  requestCamera: () => { setTimeout(() => window.__onCamera(true), 60); },
  closeApp: () => { document.body.innerHTML =
    '<p style="padding:40px;font:18px system-ui">(the app would close here)</p>'; },
  vibrate: () => {},
};

const el = {};
['sparkles', 'title', 'tTitle', 'tSub', 'mirror', 'cam', 'mFallback',
 'stage', 'chibiWrap', 'box', 'namePlate', 'line', 'caret',
 'closing', 'cText', 'veil'].forEach((k) => { el[k] = $(k); });

const sound = new Sound();
let sparkles = null;
let chibi = null;
let story = { meta: {}, beats: [] };

let scene = 'title';     // title | story | closing
let at = 0;              // which beat
let typing = false;
let busy = false;        // a scene change is in flight; ignore taps
let closed = false;
let canClose = 0;      // the closing card ignores taps until this time
let full = '';
let words = [];
let shown = 0;
let typer = 0;

/** Base pace of the reveal, per word. */
const WORD_MS = 88;

const NO_CAMERA_LINE =
  'The camera is being shy \u2014 but you are the treasure all the same.';

/* ------------------------------------------------------------------ boot */

async function boot() {
  const [svg, txt] = await Promise.all([
    fetch('img/chibi.svg').then((r) => r.text()),
    fetch('story.txt').then((r) => r.text()),
  ]);

  el.chibiWrap.innerHTML = svg;
  chibi = el.chibiWrap.querySelector('svg');
  chibi.removeAttribute('width');
  chibi.removeAttribute('height');

  story = parse(txt);
  if (story.meta.title) el.tTitle.textContent = story.meta.title;
  if (story.meta.subtitle) el.tSub.textContent = story.meta.subtitle;
  if (story.meta.name) {
    el.namePlate.textContent = story.meta.name;
    el.namePlate.classList.add('on');
  }

  sparkles = new Sparkles(el.sparkles);
  window.addEventListener('resize', () => sparkles.resize());
  requestAnimationFrame(frame);

  document.addEventListener('pointerdown', onTap, { passive: true });
}

let last = performance.now();
function frame(now) {
  const dt = Math.min(0.05, (now - last) / 1000);
  last = now;
  sparkles.frame(dt, now / 1000);
  requestAnimationFrame(frame);
}

/* ------------------------------------------------------------- the beats */

function onTap() {
  if (scene === 'title') { begin(); return; }
  if (scene === 'closing') { if (performance.now() >= canClose) finish(); return; }
  if (busy) return;
  if (typing) { finishLine(); return; }
  sound.tap();
  next();
}

async function begin() {
  if (busy) return;
  busy = true;
  scene = 'story';
  sound.start();                    // must happen inside the gesture
  el.title.classList.remove('on');
  await sleep(760);
  document.body.classList.add('talking');
  busy = false;
  next();
}

function next() {
  if (at >= story.beats.length) { toClosing(); return; }
  play(story.beats[at++]);
}

function play(b) {
  if (b.kind === 'say') { setExp(b.exp); say(b.text, false); return; }
  if (b.kind === 'narrate') { say(b.text, true); return; }
  if (b.kind === 'pose') { setPose(b.name); next(); return; }
  if (b.kind === 'wait') {
    busy = true;
    setTimeout(() => { busy = false; next(); }, b.ms);
    return;
  }
  if (b.kind === 'mirror') {
    busy = true;
    (b.on ? mirrorOn() : mirrorOff()).then(() => { busy = false; next(); });
    return;
  }
  next();
}

function setExp(e) {
  if (!chibi || chibi.dataset.exp === e) return;
  chibi.dataset.exp = e;
  // The body reacts too, not just the face: each mood has its own little
  // movement, so a change of feeling is something you see from across the
  // room rather than something you have to study the eyes for.
  el.chibiWrap.dataset.m = e;
  el.chibiWrap.classList.remove('pop');
  void el.chibiWrap.offsetWidth;        // restart the animation
  el.chibiWrap.classList.add('pop');
}

/** 'wave' or 'flower'. Swaps the raised arm for an outstretched one. */
function setPose(name) {
  if (!chibi || chibi.dataset.pose === name) return;
  chibi.dataset.pose = name;
  el.chibiWrap.classList.remove('pop');
  void el.chibiWrap.offsetWidth;
  el.chibiWrap.classList.add('pop');
  sound.chime();
}

/**
 * The reveal: a word at a time, the way a handheld RPG does it, with a
 * longer beat after punctuation so a line breathes where it was written
 * to breathe. Tapping mid-reveal finishes the panel instead of advancing.
 */
function say(text, soft) {
  full = text;
  words = text.match(/\S+\s*/g) || [];
  shown = 0;
  typing = true;
  el.line.classList.toggle('soft', !!soft);
  el.line.textContent = '';
  el.caret.classList.remove('on');
  clearTimeout(typer);
  step();
}

function step() {
  const w = words[shown] || '';
  shown++;
  el.line.textContent = words.slice(0, shown).join('');
  sound.blip();
  if (shown >= words.length) { finishLine(); return; }

  let d = WORD_MS;
  if (/[.!?]["'\u201d\u2019)]?\s*$/.test(w)) d = 330;
  else if (/[,;:\u2014]["'\u201d\u2019)]?\s*$/.test(w)) d = 240;
  if (/\n/.test(w)) d = Math.max(d, 300);
  typer = setTimeout(step, d);
}

function finishLine() {
  clearTimeout(typer);
  typing = false;
  el.line.textContent = full;
  el.caret.classList.add('on');
}

/* ----------------------------------------------------------- the mirror */

let camStream = null;
let camPending = null;
window.__onCamera = (granted) => {
  if (camPending) { const f = camPending; camPending = null; f(!!granted); }
};

async function mirrorOn() {
  document.body.classList.add('mirror');
  sound.duck(true);
  sound.chime();
  try { Native.vibrate(18); } catch {}
  await startCam();
  await sleep(760);
}

async function mirrorOff() {
  stopCam();
  document.body.classList.remove('mirror');
  sound.duck(false);
  await sleep(680);
}

async function startCam() {
  let ok = false;
  try { ok = !!Native.hasCamera(); } catch { ok = false; }

  // Permission is asked for at launch, so this is only the second chance.
  if (!ok) {
    ok = await new Promise((res) => {
      camPending = res;
      try { Native.requestCamera(); } catch { camPending = null; res(false); }
      setTimeout(() => { if (camPending) { camPending = null; res(false); } }, 25000);
    });
  }
  if (!ok) { el.mFallback.textContent = NO_CAMERA_LINE; return; }

  let gaveUp = false;
  const want = navigator.mediaDevices && navigator.mediaDevices.getUserMedia
    ? navigator.mediaDevices.getUserMedia({
        video: { facingMode: 'user', width: { ideal: 720 }, height: { ideal: 720 } },
        audio: false,
      })
    : Promise.reject(new Error('unsupported'));

  // If it answers late, after we have already moved on, shut it down so the
  // camera light does not stay on behind the rest of the story.
  want.then((st) => { if (gaveUp) st.getTracks().forEach((t) => t.stop()); },
            () => {});

  try {
    camStream = await withTimeout(want, 6000);
    el.cam.srcObject = camStream;
    el.mFallback.textContent = '';
    await el.cam.play().catch(() => {});
  } catch {
    gaveUp = true;
    el.mFallback.textContent = NO_CAMERA_LINE;
  }
}

function stopCam() {
  if (!camStream) return;
  try { camStream.getTracks().forEach((t) => t.stop()); } catch {}
  try { el.cam.srcObject = null; } catch {}
  camStream = null;
}

/* ------------------------------------------------------------ the ending */

async function toClosing() {
  scene = 'closing';
  busy = true;
  stopCam();
  document.body.classList.remove('mirror', 'talking');
  el.cText.textContent = story.meta.close || 'Happy New Year.';
  await sleep(620);
  el.closing.classList.add('on');
  sound.chime();
  canClose = performance.now() + 1800;
  busy = false;
  setTimeout(finish, 5400);
}

async function finish() {
  if (closed) return;
  closed = true;
  sound.suspend();
  el.veil.classList.add('on');
  await sleep(720);
  try { Native.closeApp(); } catch {}
}

/* --------------------------------------------------------------- native */

window.__onNativePause = () => sound.suspend();
window.__onNativeResume = () => sound.wake();
document.addEventListener('visibilitychange', () => {
  if (document.hidden) sound.suspend(); else sound.wake();
});

/* Development only, and harmless in the shipped app: ?go=400 advances a
   tap every 400ms, which is how the screenshots of the middle of the story
   get taken without a finger. */
const GO = +new URLSearchParams(location.search).get('go') || 0;
if (GO) {
  // make screenshots deterministic: a half-finished fade is not a bug
  const st = document.createElement('style');
  st.textContent = '*{transition-duration:0s!important}';
  document.head.appendChild(st);
  window.__tap = onTap;
  window.__goT = setInterval(onTap, GO);
  setInterval(() => {
    const r = (n) => { const b = $(n).getBoundingClientRect();
      return Math.round(b.left) + ',' + Math.round(b.right); };
    document.body.dataset.dev =
      `vw=${innerWidth} vh=${innerHeight} dpr=${devicePixelRatio} ` +
      `scrollW=${document.documentElement.scrollWidth} ` +
      `box=${r('box')} card=${r('line')} title=${r('tTitle')} ` +
      `sub=${r('tSub')} chibi=${r('chibiWrap')} ` +
      `titleOp=${getComputedStyle($('title')).opacity}`;
  }, 400);
}

boot();
