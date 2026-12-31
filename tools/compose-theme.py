"""
Composes the app's theme, offline, once.

Nothing about the music is generated on the phone. The phone plays a file.
That decision was made the hard way in another app, where a runtime
synthesiser turned into ear-splitting static on real Android WebViews.

The loop is seamless *by construction* rather than by crossfading:

  * the loop is exactly L seconds, and every sustained partial is snapped
    to the nearest frequency that completes a whole number of cycles in L,
    so it arrives back at its own starting phase;
  * every note is written into the buffer with wrap-around, so a chime
    struck in the last bar rings on into the first;
  * filtering and reverb are done in the frequency domain over the whole
    loop, which makes the reverb tail wrap too.

Run:  python tools/compose-theme.py
"""

import numpy as np, subprocess, os

SR = 44100
L  = 48.0                     # 16 bars at 80 BPM, to the sample
N  = int(SR * L)
BAR = 3.0                     # 4 beats at 80 BPM
BEAT = BAR / 4
OUT = os.path.join(os.path.dirname(__file__), '..', 'app', 'src', 'main',
                   'assets', 'audio', 'theme.ogg')

t = np.arange(N) / SR


def mtof(m):
    return 440.0 * 2 ** ((m - 69) / 12.0)


def snap(f):
    """Nearest frequency completing a whole number of cycles in one loop."""
    return max(1.0, round(f * L)) / L


def add(buf, start, sig):
    """Write sig into buf at start, wrapping past the end into the head."""
    s = int(start) % N
    n = len(sig)
    if s + n <= N:
        buf[s:s + n] += sig
    else:
        k = N - s
        buf[s:] += sig[:k]
        rest = sig[k:]
        while len(rest) >= N:
            buf += rest[:N]
            rest = rest[N:]
        buf[:len(rest)] += rest


def lowpass_circular(x, cut, order=2):
    """A gentle one-pole-ish rolloff applied over the whole loop at once."""
    X = np.fft.rfft(x)
    f = np.fft.rfftfreq(N, 1 / SR)
    X *= 1.0 / (1.0 + (f / cut) ** (2 * order)) ** 0.5
    return np.fft.irfft(X, n=N)


def impulse(rng, seconds, decay, predelay=0.014):
    n = int(SR * seconds)
    tt = np.arange(n) / SR
    ir = rng.standard_normal(n) * np.exp(-tt * decay)
    p = int(SR * predelay)
    ir[:p] *= np.linspace(0, 1, p) ** 3
    k = 200
    ir = np.convolve(ir, np.hanning(k) / np.hanning(k).sum(), mode='same')
    return ir / (np.sqrt(np.sum(ir ** 2)) + 1e-12)


def reverb_circular(x, ir):
    """Circular convolution: the tail wraps into the head of the loop."""
    return np.fft.irfft(np.fft.rfft(x) * np.fft.rfft(ir, n=N), n=N)


# ---------------------------------------------------------------- the song

#  F major, 80 BPM, sixteen bars that land back on the one.
F, C, Dm, Bb, Gm = 'F', 'C', 'Dm', 'Bb', 'Gm'
CHORDS = {
    'F':  (53, [53, 57, 60, 65]),      # F  A  C  F
    'C':  (48, [48, 52, 55, 60]),      # C  E  G  C
    'Dm': (50, [50, 53, 57, 62]),      # D  F  A  D
    'Bb': (46, [46, 50, 53, 58]),      # Bb D  F  Bb
    'Gm': (43, [43, 46, 50, 55]),      # G  Bb D  G
}
PROG = [F, C, Dm, Bb, F, C, Bb, C, Dm, Bb, F, C, Gm, C, F, C]

#  The music-box tune: (bar, beat, midi, beats held)
TUNE = [
    (0, 0, 72, 1.5), (0, 1.5, 77, 2.5),
    (1, 0, 76, 1.5), (1, 2.0, 79, 2.0),
    (2, 0, 77, 1.5), (2, 1.5, 74, 2.5),
    (3, 0, 77, 1.5), (3, 2.0, 81, 2.0),
    (4, 0, 84, 1.0), (4, 1.0, 81, 1.0), (4, 2.0, 77, 2.0),
    (5, 0, 79, 2.0), (5, 2.0, 76, 2.0),
    (6, 0, 74, 1.5), (6, 1.5, 77, 2.5),
    (7, 0, 76, 1.5), (7, 2.0, 79, 2.0),
    (8, 0, 81, 2.0), (8, 2.0, 77, 2.0),
    (9, 0, 74, 1.5), (9, 1.5, 70, 2.5),
    (10, 0, 72, 1.5), (10, 1.5, 77, 1.0), (10, 2.5, 81, 1.5),
    (11, 0, 79, 2.0), (11, 2.0, 76, 2.0),
    (12, 0, 82, 1.5), (12, 1.5, 79, 2.5),
    (13, 0, 81, 2.0), (13, 2.0, 79, 2.0),
    (14, 0, 77, 4.0),
    (15, 0, 76, 1.5), (15, 2.0, 79, 2.0),
]


def music_box(midi, beats, level):
    """One struck note. Near-harmonic partials, quick decay, like a chime."""
    dur = min(3.2, beats * BEAT + 1.6)
    n = int(SR * dur)
    tt = np.arange(n) / SR
    f0 = mtof(midi)
    out = np.zeros(n)
    for mult, amp, dk in ((1.0, 1.00, 2.3), (2.0, 0.46, 3.1), (3.01, 0.20, 4.2),
                          (4.17, 0.10, 5.4), (5.43, 0.055, 6.6)):
        out += amp * np.sin(2 * np.pi * f0 * mult * tt) * np.exp(-tt * dk)
    # a tiny knock at the strike, so it reads as struck and not blown
    out[:400] += np.linspace(1, 0, 400) ** 2 * 0.25 * np.sin(
        2 * np.pi * f0 * 6.2 * tt[:400])
    atk = int(SR * 0.004)
    out[:atk] *= np.linspace(0, 1, atk)
    return out * level


def pluck(midi, level):
    dur = 0.85
    n = int(SR * dur)
    tt = np.arange(n) / SR
    f0 = mtof(midi)
    out = (np.sin(2 * np.pi * f0 * tt) * np.exp(-tt * 5.0)
           + 0.30 * np.sin(2 * np.pi * f0 * 2 * tt) * np.exp(-tt * 8.0)
           + 0.12 * np.sin(2 * np.pi * f0 * 3 * tt) * np.exp(-tt * 11.0))
    atk = int(SR * 0.003)
    out[:atk] *= np.linspace(0, 1, atk)
    return out * level


def build():
    rng = np.random.default_rng(20260101)

    # --- pad: sustained, snapped, so it is exactly periodic -------------
    pad = np.zeros(N)
    for bar, name in enumerate(PROG):
        _, notes = CHORDS[name]
        t0 = bar * BAR
        # an envelope that rises and falls inside its own bar, overlapping
        # its neighbours; the sum of sixteen of these is smooth and periodic
        seg = np.clip((t - t0) / BAR, -0.45, 1.45)
        env = np.exp(-((seg - 0.5) ** 2) / (2 * 0.40 ** 2))
        env += np.exp(-((seg - 0.5 - 16) ** 2) / (2 * 0.40 ** 2))
        env += np.exp(-((seg - 0.5 + 16) ** 2) / (2 * 0.40 ** 2))
        for j, m in enumerate(notes):
            f = snap(mtof(m + 12))
            a = 0.26 / (1 + j * 0.55)
            det = snap(f * 1.0015)
            pad += env * a * (np.sin(2 * np.pi * f * t)
                              + 0.5 * np.sin(2 * np.pi * det * t + j))
    pad = lowpass_circular(pad, 2100) * 0.42

    # --- bass -----------------------------------------------------------
    bass = np.zeros(N)
    for bar, name in enumerate(PROG):
        root, _ = CHORDS[name]
        t0 = bar * BAR
        seg = np.clip((t - t0) / BAR, -0.3, 1.3)
        env = np.exp(-((seg - 0.45) ** 2) / (2 * 0.34 ** 2))
        env += np.exp(-((seg - 0.45 - 16) ** 2) / (2 * 0.34 ** 2))
        env += np.exp(-((seg - 0.45 + 16) ** 2) / (2 * 0.34 ** 2))
        f = snap(mtof(root - 12))
        bass += env * 0.112 * (np.sin(2 * np.pi * f * t)
                              + 0.16 * np.sin(2 * np.pi * snap(f * 2) * t))
    bass = lowpass_circular(bass, 430)

    # --- music box ------------------------------------------------------
    box = np.zeros(N)
    for bar, beat, midi, held in TUNE:
        add(box, SR * (bar * BAR + beat * BEAT), music_box(midi, held, 0.60))

    # --- arpeggio, eighths, quiet motion under everything ---------------
    arp = np.zeros(N)
    for bar, name in enumerate(PROG):
        _, notes = CHORDS[name]
        order = [0, 2, 1, 3, 2, 1, 3, 1]
        for k in range(8):
            m = notes[order[k]] + 24
            lvl = 0.128 * (0.72 + 0.28 * (k % 2 == 0))
            add(arp, SR * (bar * BAR + k * BEAT / 2), pluck(m, lvl))

    # --- air: a slow filtered shimmer, barely there ---------------------
    air = rng.standard_normal(N)
    air = lowpass_circular(air, 5200) - lowpass_circular(air, 2100)
    air *= 0.020 * (0.6 + 0.4 * np.sin(2 * np.pi * (2 / L) * t))
    air /= (np.abs(air).max() + 1e-9) / 0.05

    dry = pad + bass + box + arp + air
    ir = impulse(rng, 1.7, 2.6)
    wet = reverb_circular(dry, ir)
    mix = dry + 0.30 * wet / (np.abs(wet).max() + 1e-9) * np.abs(dry).max()

    # --- stereo: a few milliseconds of circular offset, nothing clever ---
    d = int(SR * 0.011)
    left = mix + 0.22 * np.roll(pad, d) + 0.18 * np.roll(arp, d)
    right = mix + 0.22 * np.roll(pad, -d) + 0.18 * np.roll(arp, -d)

    st = np.stack([left, right], axis=1)
    st -= st.mean(axis=0)                       # no DC
    st *= 0.89 / (np.abs(st).max() + 1e-9)
    # a very short fade is still worth having against sample-level clicks,
    # but it is applied circularly so the loop point stays continuous
    return st


def main():
    st = build()
    wav = os.path.join(os.path.dirname(__file__), '_theme.wav')
    import wave
    with wave.open(wav, 'w') as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes((st * 32767).astype('<i2').tobytes())
    out = os.path.abspath(OUT)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    subprocess.run(['ffmpeg', '-y', '-loglevel', 'error', '-i', wav,
                    '-c:a', 'libvorbis', '-q:a', '3', out], check=True)
    os.remove(wav)
    print('wrote', out, os.path.getsize(out), 'bytes')


if __name__ == '__main__':
    main()
