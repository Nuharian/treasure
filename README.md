# Treasure

A very small Android app. A chibi talks to you for a couple of minutes,
then turns the camera around so you are looking at yourself, and tells you
that *that* is the valuable thing. Then it says goodbye and closes.

It is about 700 KB.

---

## Writing the dialogue

Everything the app says lives in one file:

```
app/src/main/assets/story.txt
```

It is plain text. No JSON, no quotes, no commas, no escaping. Edit it,
rebuild, done.

**A blank line ends a panel.** Lines written together appear together, and
the next group is the next tap. Changing mood also starts a new panel,
because one panel can only wear one face.

```
happy: Oh, you're here!        a mood, then what he says
And you came back.             joins the panel above it

joy: A brand new panel.        a mood change starts one too

* the room goes very quiet     a * line is narration, not speech
# a note                       never shown
```

Text is revealed a word at a time, the way a handheld RPG does it, with a
longer beat after a full stop or a comma — so punctuation is also pacing.
Tapping mid-reveal finishes the panel rather than skipping it.

### Moods

`neutral` `happy` `joy` `excited` `love` `sad` `cry`
`surprised` `angry` `shy` `wink` `think` `sleepy` `proud`

### Tags

| tag | what it does |
|---|---|
| `[name] Kai` | the little pink name tag on the dialogue box |
| `[title] ...` | the big opening card |
| `[subtitle] ...` | the small line under it |
| `[pose] wave` | waving — his default |
| `[pose] flower` | holding out a flower |
| `[wait] 1200` | pause, in milliseconds |
| `[mirror]` | the camera opens; lines after it play over it |
| `[/mirror]` | the camera closes again |
| `[close] ...` | the last card, then the app closes itself |

Anything the parser does not understand becomes a line of dialogue rather
than being thrown away, so a typo costs you one odd line and never a blank
app.

Keep each line to roughly two sentences, so it fits the box.

---

## The chibi

`app/src/main/assets/img/chibi.svg` — one vector file holding all fourteen
expressions and both poses. The body is drawn once; only the eyes, brows,
mouth and the marks around his head are swapped, so the character cannot
drift between moods the way a generated sprite sheet would.

```js
chibi.dataset.exp  = 'joy';      // the face
chibi.dataset.pose = 'flower';   // the arm
```

Each mood also carries its own body movement — a bounce on `joy`, a jolt on
`surprised`, a shake on `angry`, a shrink on `shy` — defined in `app.css`
under `#chibiWrap.pop[data-m="…"]`. The face alone is easy to miss on a
phone; the movement is what makes someone look.

Adding a fifteenth mood means one `<g class="x x-yourmood">` with a pair of
eyes, a pair of brows and a mouth, one entry in the CSS list at the top of
the SVG, and one entry in `EXPRESSIONS` in `js/story.js`.

---

## The mirror

The front camera is shown live, in a round frame, and that is all. Nothing
is captured, nothing is written to disk, and nothing is uploaded. The
`<video>` element is mirrored horizontally, because a person expects to see
what a mirror would show them, not what a photograph would.

Permissions are all requested at launch, before the page loads, so the
system dialogs are out of the way before the story starts.

If the camera is refused, missing, or simply does not answer within six
seconds, the mirror shows a line of text instead and the story carries on.
A camera that never answers must not be able to halt the app, and on a
device with no usable camera `getUserMedia` can hang rather than fail.

---

## The music

`tools/compose-theme.py` composes it offline, once; the phone only plays a
file. Sixteen bars of F major at 80 BPM — music box, pad, soft arpeggio,
bass — as one 48-second OGG.

The loop is seamless *by construction* rather than by crossfading:

* every sustained partial is snapped to the nearest frequency that
  completes a whole number of cycles in the loop, so it returns to its own
  starting phase;
* every struck note is written into the buffer with wrap-around, so a chime
  struck in the last bar rings on into the first;
* filtering and reverb are done in the frequency domain across the whole
  loop, which makes the reverb tail wrap too.

Measured after a full encode/decode round trip: exactly 48.0000 s, and the
waveform is continuous in both value and slope across the join.

To rebuild it: `python tools/compose-theme.py` (needs numpy and ffmpeg).

### Why not synthesise it on the phone

That was tried in another app and produced ear-splitting static on real
Android WebViews. The audio context here is created once on a real tap and
is then **never suspended** — suspending it stops the thread filling the
audio buffer while the output stream goes on draining it, and a starved
stream repeats its last buffer as a hard buzz. To go quiet, the app fades
the gain and stops the source.

---

## Why it is small

| | |
|---|---|
| No 3D, no WebGL | flat vector and CSS; cheapest thing a phone can draw |
| No `appcompat` | `android.app.Activity` plus the platform permission API |
| No `-ktx` artifacts | they drag in ~500 classes of kotlinx-coroutines for extensions never called |
| R8 on release | 3.8 MB → 0.7 MB, and it removes coroutines entirely |

The release build is signed with the debug key, deliberately, so each new
build installs straight over the last one.

---

## Building and publishing

```bash
./publish.sh "what changed"
```

Builds the release APK, writes `site/update.json`, and deploys `site/` to
Vercel. Bump `versionCode` **and** `versionName` in `app/build.gradle.kts`
first — the script refuses to publish a manifest that is not newer than the
one already live, and the in-app updater compares `versionCode`.

Live at <https://treasure-updates.vercel.app>.
