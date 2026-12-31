/**
 * The script parser.
 *
 * The whole point of this file is that story.txt stays something a person
 * can edit without knowing anything about code: no JSON, no quotes, no
 * commas, no escaping. A line is either a note, a tag, or somebody talking.
 *
 *   # this is a note and is ignored
 *   [name] Kai                 who the name plate says is speaking
 *   [title] A New Year Thing   the opening card
 *   [subtitle] for you
 *   happy: Oh, you're here.    an expression, then what he says
 *   And you came back.         no expression given: keeps the last one
 *   * the room goes quiet      a line starting with * is narration
 *   [mirror]                   the camera opens; lines after it play over it
 *   [/mirror]                  the camera closes again
 *   [close] see you next year  the final card, then the app closes
 *
 * Anything it does not understand is treated as a line of dialogue rather
 * than thrown away, so a typo costs a stray line and never a blank app.
 */

export const EXPRESSIONS = [
  'neutral', 'happy', 'joy', 'sad', 'cry', 'surprised',
  'angry', 'shy', 'wink', 'think', 'sleepy', 'proud',
];
const KNOWN = new Set(EXPRESSIONS);

export function parse(text) {
  const meta = { name: '', title: '', subtitle: '', close: '' };
  const beats = [];
  let exp = 'neutral';

  for (const raw of String(text).split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith('#')) continue;

    const tag = line.match(/^\[\s*([^\]]+?)\s*\]\s*(.*)$/);
    if (tag) {
      const k = tag[1].toLowerCase();
      const v = tag[2].trim();
      if (k === 'name') meta.name = v;
      else if (k === 'title') meta.title = v;
      else if (k === 'subtitle') meta.subtitle = v;
      else if (k === 'close') meta.close = v;
      else if (k === 'mirror') beats.push({ kind: 'mirror', on: true });
      else if (k === '/mirror') beats.push({ kind: 'mirror', on: false });
      else if (k === 'wait') beats.push({ kind: 'wait', ms: Math.min(4000, +v || 900) });
      continue;
    }

    if (line.startsWith('*')) {
      beats.push({ kind: 'narrate', text: line.slice(1).trim() });
      continue;
    }

    const said = line.match(/^([A-Za-z]+)\s*:\s*([\s\S]*)$/);
    if (said && KNOWN.has(said[1].toLowerCase())) {
      exp = said[1].toLowerCase();
      const t = said[2].trim();
      if (t) beats.push({ kind: 'say', exp, text: t });
      continue;
    }

    beats.push({ kind: 'say', exp, text: line });
  }

  return { meta, beats };
}
