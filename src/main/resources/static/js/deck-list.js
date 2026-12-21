// Reads a deck list with one card per line, such as "4 Lightning Bolt". JSON card counts work too.

const deckHeading = /^(deck|main ?deck|main ?board|lands?|creatures?|spells?|artifacts?|enchantments?|instants?|sorcer(y|ies)|other( spells)?)\s*(\(\d+\))?\s*:?$/i;

/** Returns card counts by exact card name. The sideboard is left out, because games have no sideboarding. */
function parseDeckList(text, knownNames) {
  if (text.trim().startsWith("{")) return parseJsonDeck(text);
  const names = new Map([...knownNames].map(name => [name.toLowerCase(), name]));
  const deck = {};
  const unknown = new Set();
  for (const rawLine of text.split("\n")) {
    const line = rawLine.trim();
    if (/^sideboard\b/i.test(line)) break;
    // MTG Arena starts its lists with "About" and "Name <deck name>".
    if (!line || /^(\/\/|#|sb:|about$|name\s)/i.test(line) || deckHeading.test(line)) continue;
    const [, count, rest] = line.match(/^(?:(\d+)\s*x?\s+)?(.+)$/i);
    // Some sites add the printing, such as "4 Lightning Bolt (LEA) 161".
    const written = rest.replace(/\s+\([a-z0-9]{2,5}\)(\s+\S+)?$/i, "").replace(/[\u2018\u2019]/g, "'").trim();
    const name = names.get(written.toLowerCase());
    if (name) deck[name] = (deck[name] || 0) + Number(count || 1);
    else unknown.add(written);
  }
  if (unknown.size) throw new Error(`These cards are not in the game yet: ${[...unknown].join(", ")}.`);
  return deck;
}

function parseJsonDeck(text) {
  try { return JSON.parse(text); }
  catch { throw new Error("The deck starts with { but is not valid JSON. Write one card per line instead, such as \"4 Lightning Bolt\"."); }
}
