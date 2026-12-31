/**
 * The script parser.
 *
 * story.txt stays something a person can edit without knowing any code:
 * no JSON, no quotes, no commas, no escaping.
 *
 * A BLANK LINE ENDS A PANEL. Lines written together appear together, and
 * the next group is the next tap. Changing mood also starts a new panel,
 * because one panel can only wear one face.
 *
 *   # a note, never shown
 *   [name] Kai                 the name tag on the box
 *   [title] ...                the opening card
 *   [subtitle] ...
 *   [pose] flower              'wave' or 'flower'
 *   [wait] 900                 a pause, in milliseconds
 *   [mirror]  [/mirror]        the camera opens and closes
 *   [close] ...                the final card, then the app closes
 *
 *   happy: Oh, you're here.    a mood, then what he says
 *   And you came back.         joins the panel above it
 *   * the room goes quiet      narration, not speech
 *
 * Anything it cannot read becomes a line of dialogue rather than being
 * thrown away: a typo should cost one odd line, never a blank app.
 */

export const EXPRESSIONS = [
  'neutral', 'happy', 'joy', 'excited', 'love', 'sad', 'cry',
  'surprised', 'angry', 'shy', 'wink', 'think', 'sleepy', 'proud',
];
const KNOWN = new Set(EXPRESSIONS);
const POSES = new Set(['wave', 'flower']);

export function parse(text) {
  const meta = { name: '', title: '', subtitle: '', close: '' };
  const beats = [];
  let exp = 'neutral';
  let buf = null;

  const flush = () => {
    if (buf && buf.lines.length) {
      beats.push({ kind: 'say', exp: buf.exp, text: buf.lines.join('\n') });
    }
    buf = null;
  };

  for (const raw of String(text).split(/\r?\n/)) {
    const line = raw.trim();

    if (!line) { flush(); continue; }          // a blank line ends the panel
    if (line.startsWith('#')) continue;        // a note does not

    const tag = line.match(/^\[\s*([^\]]+?)\s*\]\s*(.*)$/);
    if (tag) {
      flush();
      const k = tag[1].toLowerCase();
      const v = tag[2].trim();
      if (k === 'name') meta.name = v;
      else if (k === 'title') meta.title = v;
      else if (k === 'subtitle') meta.subtitle = v;
      else if (k === 'close') meta.close = v;
      else if (k === 'mirror') beats.push({ kind: 'mirror', on: true });
      else if (k === '/mirror') beats.push({ kind: 'mirror', on: false });
      else if (k === 'wait') beats.push({ kind: 'wait', ms: Math.min(4000, +v || 900) });
      else if (k === 'pose' && POSES.has(v.toLowerCase())) {
        beats.push({ kind: 'pose', name: v.toLowerCase() });
      }
      continue;
    }

    if (line.startsWith('*')) {
      flush();
      beats.push({ kind: 'narrate', exp, text: line.slice(1).trim() });
      continue;
    }

    const said = line.match(/^([A-Za-z]+)\s*:\s*([\s\S]*)$/);
    if (said && KNOWN.has(said[1].toLowerCase())) {
      flush();
      exp = said[1].toLowerCase();
      buf = { exp, lines: [] };
      const t = said[2].trim();
      if (t) buf.lines.push(t);
      continue;
    }

    if (!buf) buf = { exp, lines: [] };
    buf.lines.push(line);
  }

  flush();
  return { meta, beats };
}
